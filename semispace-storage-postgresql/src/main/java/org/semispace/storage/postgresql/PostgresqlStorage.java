/*
 * Copyright © 2026 Erlend Nossum
 *
 * This file is part of the semispace project.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.semispace.storage.postgresql;

import module java.base;
import org.postgresql.PGStatement;
import org.semispace.exception.SemiSpaceInternalException;
import org.semispace.spi.SerializedObject;
import org.semispace.spi.SpaceStorage;
import org.semispace.spi.StorageEvent;
import org.semispace.spi.StorageEvent.Kind;
import static org.semispace.spi.StorageEvent.Kind.AVAILABLE;
import static org.semispace.spi.StorageEvent.Kind.EXPIRED;
import static org.semispace.spi.StorageEvent.Kind.RENEWED;
import static org.semispace.spi.StorageEvent.Kind.TAKEN;
import org.semispace.spi.StoredEntry;

import javax.sql.DataSource;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import static java.util.Objects.requireNonNull;

/// Keeps the entries in PostgreSQL. Spaces on different servers share the entries when they use the same database.
///
/// The table must exist. It is defined in `META-INF/semispace/postgresql.sql`. The content must be JSON,
/// and is returned in a canonical format: sorted properties, no whitespace, and no exponents in numbers.
///
/// Each operation is one statement, which also sends the event about it. The event is therefore sent if, and only if,
/// the change is committed. The clock of the database decides when leases end.
public final class PostgresqlStorage implements SpaceStorage {

    /// Identifies the table, as spaces in other schemas of the same database must not get the events.
    static final String CHANNEL = "'semispace_' || 'semispace_entry'::regclass::oid";

    /// PostgreSQL refuses messages of 8000 bytes or more, and a character is at most 4 bytes.
    private static final int MESSAGE_LENGTH = 1900;

    /// Well within what a `timestamptz` can hold.
    private static final Duration LONGEST_LEASE = Duration.ofDays(100_000 * 365L);

    private static final String END_OF_LEASE = "now() + ? * interval '1 microsecond'";

    private static final String LIVE_UNTIL_MICROS = "(extract(epoch FROM live_until) * 1000000)::bigint";

    private static final String COLUMNS =
            "id, entry_group, search, type, content, " + LIVE_UNTIL_MICROS + " AS live_until_micros";

    private static final String MATCHING = """
            FROM semispace_entry
            WHERE entry_group = ? AND search @> ?::jsonb AND live_until >= now()
            ORDER BY id
            LIMIT 1
            """;

    private static final String INSERT = publishing(AVAILABLE, """
            INSERT INTO semispace_entry (entry_group, search, type, content, live_until)
            VALUES (?, ?::jsonb, ?, ?::jsonb, %s)
            """.formatted(END_OF_LEASE));

    private static final String FIND = "SELECT " + COLUMNS + " " + MATCHING;

    /// Passes entries which others are about to take, instead of waiting for them.
    private static final String TAKE = publishing(TAKEN, """
            DELETE FROM semispace_entry
            WHERE id = (SELECT id %s FOR UPDATE SKIP LOCKED)
            """.formatted(MATCHING));

    private static final String FIND_BY_ID =
            "SELECT " + COLUMNS + " FROM semispace_entry WHERE id = ? AND live_until >= now()";

    private static final String CANCEL = publishing(EXPIRED, "DELETE FROM semispace_entry WHERE id = ?");

    private static final String RENEW = publishing(RENEWED, """
            UPDATE semispace_entry SET live_until = %s
            WHERE id = ? AND live_until >= now()
            """.formatted(END_OF_LEASE));

    /// Entries are locked first, as several spaces doing this at the same time could otherwise cause a deadlock.
    private static final String REMOVE_EXPIRED = publishing(EXPIRED, """
            DELETE FROM semispace_entry
            WHERE id IN (SELECT id FROM semispace_entry WHERE live_until < now() FOR UPDATE SKIP LOCKED)
            """);

    private static final String SIZE = "SELECT count(*) FROM semispace_entry";

    private final DataSource dataSource;

    private final EventReceiver events;

    /// @param dataSource Should be a connection pool. One connection is kept until the storage is closed, in order to
    ///                   receive events. It must be connected directly to PostgreSQL, or through a pool in session mode.
    public PostgresqlStorage(DataSource dataSource) {
        this.dataSource = requireNonNull(dataSource, "dataSource");
        this.events = EventReceiver.open(dataSource);
    }

    /// Send an event about each row which the statement changes. It is split into as many messages as needed, which
    /// [EventReceiver] joins. PostgreSQL delivers the messages of a transaction together, and in the same order.
    ///
    /// Each message starts with its number, the number of messages, and the id. Without this, PostgreSQL would leave out
    /// messages with the same text.
    private static String publishing(Kind kind, String statement) {
        return """
                WITH changed AS (
                    %s RETURNING *
                ), event AS (
                    SELECT *, jsonb_build_object(
                        'kind', '%s',
                        'id', id,
                        'group', entry_group,
                        'search', search,
                        'liveUntilMicros', %s
                    )::text AS event
                    FROM changed
                )
                SELECT %s, (
                    SELECT count(pg_notify(%s, concat_ws('/', part, parts, id, substr(event, (part - 1) * %d + 1, %d)))::text)
                    FROM ceil(length(event) / %d.0) AS parts, generate_series(1, parts::int) AS part
                )
                FROM event
                """.formatted(
                statement, kind, LIVE_UNTIL_MICROS, COLUMNS, CHANNEL, MESSAGE_LENGTH, MESSAGE_LENGTH, MESSAGE_LENGTH);
    }

    private static <T> List<T> read(PreparedStatement statement, RowMapper<T> mapper) throws SQLException {
        try (var rows = statement.executeQuery()) {
            var result = new ArrayList<T>();
            while (rows.next()) {
                result.add(mapper.map(rows));
            }
            return result;
        }
    }

    private static StoredEntry toEntry(ResultSet row) throws SQLException {
        return new StoredEntry(
                row.getLong("id"),
                row.getString("entry_group"),
                JsonConverter.readMap(row.getString("search")),
                new SerializedObject(row.getString("type"), JsonConverter.canonical(row.getString("content"))),
                JsonConverter.instantOf(row.getLong("live_until_micros"))
        );
    }

    private static long micros(Duration lease) {
        return TimeUnit.MICROSECONDS.convert(lease.compareTo(LONGEST_LEASE) < 0 ? lease : LONGEST_LEASE);
    }

    @Override
    public boolean supports(String mediaType) {
        return mediaType.equals("application/json");
    }

    @Override
    public void subscribe(Consumer<StorageEvent> subscriber) {
        events.subscribe(subscriber);
    }

    @Override
    public StoredEntry insert(String group, Map<String, String> searchMap, SerializedObject content, Duration lease) {
        return entries(INSERT, group, JsonConverter.write(searchMap), content.type(), content.content(), micros(lease))
                .getFirst();
    }

    @Override
    public Optional<StoredEntry> find(String group, Map<String, String> template) {
        return entries(FIND, group, JsonConverter.write(template)).stream().findFirst();
    }

    @Override
    public Optional<StoredEntry> take(String group, Map<String, String> template) {
        return entries(TAKE, group, JsonConverter.write(template)).stream().findFirst();
    }

    @Override
    public Optional<StoredEntry> findById(long id) {
        return entries(FIND_BY_ID, id).stream().findFirst();
    }

    @Override
    public boolean cancel(long id) {
        return !entries(CANCEL, id).isEmpty();
    }

    @Override
    public boolean renew(long id, Duration lease) {
        return !entries(RENEW, micros(lease), id).isEmpty();
    }

    @Override
    public int removeExpired() {
        return query(REMOVE_EXPIRED, row -> row.getLong("id")).size();
    }

    @Override
    public long size() {
        return query(SIZE, row -> row.getLong(1)).getFirst();
    }

    /// Stop receiving events. The entries remain in the database, and the data source is not closed.
    @Override
    public void close() {
        events.close();
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + dataSource + "]";
    }

    private List<StoredEntry> entries(String sql, Object... parameters) {
        return query(sql, PostgresqlStorage::toEntry, parameters);
    }

    /// Statements are not prepared on the server. PostgreSQL would then use the same plan for all templates, which does
    /// not use the index on the search map.
    private <T> List<T> query(String sql, RowMapper<T> mapper, Object... parameters) {
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(true);
            try (var statement = connection.prepareStatement(sql)) {
                statement.unwrap(PGStatement.class).setPrepareThreshold(0);
                for (int i = 0; i < parameters.length; i++) {
                    statement.setObject(i + 1, parameters[i]);
                }
                return read(statement, mapper);
            }
        } catch (SQLException e) {
            throw new SemiSpaceInternalException("Statement failed in PostgreSQL: " + sql, e);
        }
    }

    @FunctionalInterface
    private interface RowMapper<T> {
        T map(ResultSet row) throws SQLException;
    }
}
