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
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.postgresql.PGConnection;
import org.postgresql.ds.PGSimpleDataSource;
import org.semispace.exception.SemiSpaceInternalException;
import org.semispace.spi.SerializedObject;
import org.semispace.spi.SpaceStorage;
import org.semispace.spi.StorageEvent;
import static org.semispace.spi.StorageEvent.Kind.AVAILABLE;
import static org.semispace.spi.StorageEvent.Kind.EXPIRED;
import static org.semispace.spi.StorageEvent.Kind.TAKEN;
import org.semispace.storage.tests.SpaceStorageContract;
import org.tabletest.junit.TableTest;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/// Needs Docker.
class PostgresqlStorageTest extends SpaceStorageContract {

    private static final PostgreSQLContainer POSTGRESQL = new PostgreSQLContainer("postgres:19-alpine");

    private static final SerializedObject CONTENT = new SerializedObject("org.example.Order", "{\"name\":\"a\"}");

    private static final Duration LEASE = Duration.ofHours(1);

    private static HikariDataSource dataSource;

    @BeforeAll
    static void startDatabase() throws Exception {
        POSTGRESQL.start();
        dataSource = connectionPool("public");
        createTable(dataSource);
        createTable(dataSource); // The script can be run again
    }

    @AfterAll
    static void stopDatabase() {
        dataSource.close();
        POSTGRESQL.stop();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static int notificationsIn(HikariDataSource pool) throws SQLException {
        var connections = new ArrayList<Connection>();
        int notifications = 0;
        try {
            while (pool.getHikariPoolMXBean().getIdleConnections() > 0) {
                var connection = pool.getConnection();
                connections.add(connection);
                notifications += connection.unwrap(PGConnection.class).getNotifications().length;
            }
        } finally {
            for (var connection : connections) {
                connection.close();
            }
        }
        return notifications;
    }

    /// Writes until an event arrives, as it is not known when the storage is connected again.
    private static void assertEventsArrive(SpaceStorage storage, BlockingQueue<StorageEvent> events) throws Exception {
        for (int i = 0; i < 100; i++) {
            storage.insert("orders", Map.of(), CONTENT, LEASE);
            if (events.poll(100, TimeUnit.MILLISECONDS) != null) {
                return;
            }
        }
        fail("No events arrived");
    }

    /// Breaks those which receive events, and leaves the others in the pool alone.
    private static void breakConnections(DataSource maintenance) {
        execute(maintenance, "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE query LIKE 'LISTEN %'");
    }

    private static DataSource withoutPool(String database) {
        var source = new PGSimpleDataSource();
        source.setServerNames(new String[]{POSTGRESQL.getHost()});
        source.setPortNumbers(new int[]{POSTGRESQL.getMappedPort(5432)});
        source.setDatabaseName(database);
        source.setUser(POSTGRESQL.getUsername());
        source.setPassword(POSTGRESQL.getPassword());
        return source;
    }

    private static BlockingQueue<StorageEvent> eventsOf(SpaceStorage storage) {
        var events = new LinkedBlockingQueue<StorageEvent>();
        storage.subscribe(events::add);
        return events;
    }

    private static StorageEvent next(BlockingQueue<StorageEvent> events) throws InterruptedException {
        return events.poll(10, TimeUnit.SECONDS);
    }

    private static HikariDataSource connectionPool(String schema) {
        var config = new HikariConfig();
        config.setJdbcUrl(POSTGRESQL.getJdbcUrl());
        config.setUsername(POSTGRESQL.getUsername());
        config.setPassword(POSTGRESQL.getPassword());
        config.setSchema(schema);
        config.setMaximumPoolSize(12);
        config.setMinimumIdle(1);
        return new HikariDataSource(config);
    }

    private static void createTable(DataSource dataSource) throws IOException {
        try (var script = PostgresqlStorage.class.getResourceAsStream("/META-INF/semispace/postgresql.sql")) {
            execute(dataSource, new String(script.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static void execute(DataSource dataSource, String sql) {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("Could not execute " + sql, e);
        }
    }

    @Override
    protected SpaceStorage createStorage() {
        execute(dataSource, "TRUNCATE semispace_entry");
        return new PostgresqlStorage(dataSource);
    }

    @Override
    protected int entriesPerThread() {
        return 25;
    }

    @Override
    protected void letTimePass(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @TableTest("""
            Scenario              | Inserted                           | Returned?
            Already canonical     | '{"a":[1,{"b":null}],"long":true}' | '{"a":[1,{"b":null}],"long":true}'
            Sorted by name        | '{"b":1,"aa":2}'                   | '{"aa":2,"b":1}'
            Whitespace is removed | '{ "a" : [1, 2] }'                 | '{"a":[1,2]}'
            Whitespace in values  | '{"a":" b  c "}'                   | '{"a":" b  c "}'
            Precise numbers       | '[1.50,12345678901234567890.123]'  | '[1.50,12345678901234567890.123]'
            Exponents             | '[1E+3,1E-7]'                      | '[1000,0.0000001]'
            Other characters      | '{"å":"☕/"}'                       | '{"å":"☕/"}'
            """)
    void contentIsReturnedInCanonicalFormat(String inserted, String returned) {
        try (var storage = createStorage()) {
            var entry = storage.insert("orders", Map.of(), new SerializedObject("Order", inserted), LEASE);

            assertEquals(returned, entry.content().content());
            assertEquals(Optional.of(entry), storage.findById(entry.id()));
        }
    }

    @Test
    void storagesWithTheSameDatabaseGetEventsFromEachOther() throws Exception {
        try (var one = new PostgresqlStorage(dataSource); var other = new PostgresqlStorage(dataSource)) {
            var eventsOfOne = eventsOf(one);
            var eventsOfOther = eventsOf(other);

            var inserted = one.insert("orders", Map.of("name", "a"), CONTENT, LEASE);
            assertEquals(Optional.of(inserted), other.take("orders", Map.of("name", "a")));

            for (var events : List.of(eventsOfOne, eventsOfOther)) {
                assertEquals(StorageEvent.of(AVAILABLE, inserted), next(events));
                assertEquals(StorageEvent.of(TAKEN, inserted), next(events));
            }
        }
    }

    @Test
    void schemasAreSeparateSpaces() throws Exception {
        execute(dataSource, "CREATE SCHEMA another");
        try (var anotherPool = connectionPool("another")) {
            createTable(anotherPool);
            try (var one = new PostgresqlStorage(dataSource); var another = new PostgresqlStorage(anotherPool)) {
                var events = eventsOf(another);

                one.insert("orders", Map.of("name", "one"), CONTENT, LEASE);
                var inserted = another.insert("orders", Map.of("name", "another"), CONTENT, LEASE);

                assertEquals(StorageEvent.of(AVAILABLE, inserted), next(events));
                assertEquals(1, another.size());
            }
        }
    }

    @Test
    void entriesRemainWhenTheStorageIsClosed() {
        try (var closed = new PostgresqlStorage(dataSource)) {
            closed.insert("orders", Map.of("name", "remains"), CONTENT, LEASE);
        }
        try (var reopened = new PostgresqlStorage(dataSource)) {
            assertEquals(CONTENT, reopened.find("orders", Map.of("name", "remains")).orElseThrow().content());
        }
    }

    /// They need many messages each, and most of the messages have the same text.
    @Test
    void largeEventsArrive() throws Exception {
        try (var storage = createStorage()) {
            var events = eventsOf(storage);
            var searchMap = Map.of("name", "\uD83D\uDE00".repeat(20_000), "path", "a/b");

            var inserted = storage.insert("orders", searchMap, CONTENT, LEASE);
            assertEquals(StorageEvent.of(AVAILABLE, inserted), next(events));
            assertEquals(Optional.of(inserted), storage.take("orders", searchMap));
            assertEquals(StorageEvent.of(TAKEN, inserted), next(events));

            var one = storage.insert("orders", searchMap, CONTENT, Duration.ZERO);
            var other = storage.insert("orders", searchMap, CONTENT, Duration.ZERO);
            assertEquals(StorageEvent.of(AVAILABLE, one), next(events));
            assertEquals(StorageEvent.of(AVAILABLE, other), next(events));
            assertEquals(2, storage.removeExpired());
            assertEquals(
                    Set.of(StorageEvent.of(EXPIRED, one), StorageEvent.of(EXPIRED, other)),
                    Set.of(next(events), next(events)));
        }
    }

    @Test
    @ExtendWith(IntendedErrors.class)
    void subscriberWhichFailsDoesNotStopTheEvents() throws Exception {
        try (var storage = new PostgresqlStorage(dataSource)) {
            var events = eventsOf(storage);
            storage.subscribe(_ -> {
                IllegalStateException ise = new IllegalStateException("Intended by the test");
                ise.setStackTrace(new StackTraceElement[0]);
                throw ise;
            });

            var first = storage.insert("orders", Map.of(), CONTENT, LEASE);
            var second = storage.insert("orders", Map.of(), CONTENT, LEASE);

            assertEquals(StorageEvent.of(AVAILABLE, first), next(events));
            assertEquals(StorageEvent.of(AVAILABLE, second), next(events));
        }
    }

    @Test
    @ExtendWith(IntendedErrors.class)
    void eventsArriveAgainAfterABrokenConnection() throws Exception {
        try (var storage = new PostgresqlStorage(dataSource)) {
            var events = eventsOf(storage);

            breakConnections(withoutPool("postgres"));

            assertEventsArrive(storage, events);
        }
    }

    /// Without a connection pool, as the pool would do some of the waiting.
    @Test
    @ExtendWith(IntendedErrors.class)
    void eventsArriveAgainAfterTheDatabaseWasDown() throws Exception {
        try (var storage = new PostgresqlStorage(withoutPool(POSTGRESQL.getDatabaseName()))) {
            var events = eventsOf(storage);
            var maintenance = withoutPool("postgres");

            execute(maintenance, "ALTER DATABASE test ALLOW_CONNECTIONS false");
            try {
                breakConnections(maintenance);
                letTimePass(Duration.ofMillis(1500)); // Longer than it takes to try again
            } finally {
                execute(maintenance, "ALTER DATABASE test ALLOW_CONNECTIONS true");
            }

            assertEventsArrive(storage, events);
        }
    }

    @Test
    @ExtendWith(IntendedErrors.class)
    void unknownMessageDoesNotStopTheEvents() throws Exception {
        try (var storage = new PostgresqlStorage(dataSource)) {
            var events = eventsOf(storage);

            execute(dataSource, "SELECT pg_notify(" + PostgresqlStorage.CHANNEL + ", 'unknown')");
            var inserted = storage.insert("orders", Map.of(), CONTENT, LEASE);

            assertEquals(StorageEvent.of(AVAILABLE, inserted), next(events));
        }
    }

    /// The next one to use the connection could be another storage, which must not get old events.
    @Test
    void eventsWhichArriveWhileClosingAreNotLeftInTheConnection() throws Exception {
        try (var pool = connectionPool("public")) {
            var storage = new PostgresqlStorage(pool);
            var delivering = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            storage.subscribe(_ -> {
                delivering.countDown();
                awaitQuietly(release);
            });

            storage.insert("orders", Map.of(), CONTENT, LEASE);
            awaitQuietly(delivering);
            storage.insert("orders", Map.of(), CONTENT, LEASE);
            var closing = Thread.ofPlatform().start(storage::close);
            while (closing.getState() != Thread.State.TIMED_WAITING) {
                Thread.sleep(5);
            }
            release.countDown();
            closing.join();

            assertEquals(0, notificationsIn(pool));
        }
    }

    @Test
    void missingTableIsDiscoveredAtOnce() {
        try (var pool = connectionPool("missing")) {
            assertThrows(SemiSpaceInternalException.class, () -> new PostgresqlStorage(pool));
        }
    }
}
