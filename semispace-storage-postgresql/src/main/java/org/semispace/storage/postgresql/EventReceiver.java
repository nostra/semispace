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
import org.postgresql.PGConnection;
import org.semispace.exception.SemiSpaceInternalException;
import org.semispace.spi.StorageEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import static java.util.Objects.requireNonNull;

/// Receives the events which all storages with the same table send, including the one which owns this receiver. It has a
/// connection and a thread of its own.
///
/// A broken connection is replaced. Events sent in the meantime are lost.
final class EventReceiver implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(EventReceiver.class);

    /// How long it can take to close. Events are received at once, and nothing is sent to the database while waiting.
    private static final int WAIT_MS = 50;

    /// A connection can be broken without anyone telling, such as when a server loses its power.
    private static final Duration CHECK_INTERVAL = Duration.ofSeconds(10);

    private static final int CHECK_TIMEOUT_SECONDS = 5;

    private static final Duration RETRY_INTERVAL = Duration.ofSeconds(1);

    /// The data source may need long to give up when the database is down.
    private static final Duration LONGEST_CLOSE = Duration.ofSeconds(5);

    private final DataSource dataSource;

    private final List<Consumer<StorageEvent>> subscribers = new CopyOnWriteArrayList<>();

    private final CountDownLatch closed = new CountDownLatch(1);

    private final Thread thread;

    /// What has arrived of the current event. Only used by the thread.
    private final StringBuilder event = new StringBuilder();

    private EventReceiver(DataSource dataSource, Connection connection) {
        this.dataSource = dataSource;
        this.thread = Thread.ofPlatform().daemon().name("semispace-postgresql-events").unstarted(() -> run(connection));
    }

    /// Events sent after this method has returned, are received.
    static EventReceiver open(DataSource dataSource) {
        try {
            var receiver = new EventReceiver(dataSource, connect(dataSource));
            receiver.thread.start();
            return receiver;
        } catch (SQLException e) {
            throw new SemiSpaceInternalException("Could not listen for events. Does the table semispace_entry exist?", e);
        }
    }

    private static Connection connect(DataSource dataSource) throws SQLException {
        var connection = dataSource.getConnection();
        try {
            listen(connection);
            return connection;
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }

    private static void listen(Connection connection) throws SQLException {
        connection.setAutoCommit(true);
        try (var statement = connection.createStatement(); var row = statement.executeQuery("SELECT " + PostgresqlStorage.CHANNEL)) {
            row.next();
            var channel = row.getString(1);
            statement.execute("LISTEN " + channel);
        }
    }

    private static void check(Connection connection) throws SQLException {
        if (!connection.isValid(CHECK_TIMEOUT_SECONDS)) {
            connection.abort(Runnable::run);
            throw new SQLException("No answer from the database within " + CHECK_TIMEOUT_SECONDS + " seconds");
        }
    }

    /// The connection may be used by others, if it is from a pool. If it is broken, this fails, and tells the pool so.
    private static void stopListening(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("UNLISTEN *");
        }
        // Events which have arrived since the last time are kept in the connection
        connection.unwrap(PGConnection.class).getNotifications();
    }

    void subscribe(Consumer<StorageEvent> subscriber) {
        subscribers.add(requireNonNull(subscriber, "subscriber"));
    }

    @Override
    public void close() {
        closed.countDown();
        try {
            thread.join(LONGEST_CLOSE);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    private void run(Connection first) {
        var connection = Optional.of(first);
        while (connection.isPresent()) {
            receiveFrom(connection.get());
            connection = reconnect();
        }
    }

    /// Returns when the receiver is closed, or the connection is broken.
    private void receiveFrom(Connection connection) {
        try (connection; Listening _ = () -> stopListening(connection)) {
            receiveUntilClosed(connection);
        } catch (SQLException e) {
            log.warn("Lost the connection which receives events. Listeners are not notified until there is a new one.", e);
        }
    }

    private void receiveUntilClosed(Connection connection) throws SQLException {
        var notifications = connection.unwrap(PGConnection.class);
        var checked = System.nanoTime();
        while (!isClosed()) {
            for (var notification : notifications.getNotifications(WAIT_MS)) {
                receive(notification.getParameter());
            }
            if (System.nanoTime() - checked > CHECK_INTERVAL.toNanos()) {
                check(connection);
                checked = System.nanoTime();
            }
        }
    }

    /// @return Empty if the receiver is closed
    private Optional<Connection> reconnect() {
        while (!isClosed()) {
            try {
                var connection = connect(dataSource);
                log.info("Receives events again");
                return Optional.of(connection);
            } catch (SQLException | RuntimeException e) {
                log.debug("Could not connect. Trying again in {}", RETRY_INTERVAL, e);
                pause();
            }
        }
        return Optional.empty();
    }

    /// Ends at once if the receiver is closed.
    private void pause() {
        try {
            closed.await(RETRY_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException _) {
            closed.countDown();
            Thread.currentThread().interrupt();
        }
    }

    private boolean isClosed() {
        return closed.getCount() == 0;
    }

    /// The thread must survive a failing subscriber, as there will be more events.
    private void receive(String message) {
        try {
            join(message).map(JsonConverter::readEvent).ifPresent(this::deliver);
        } catch (RuntimeException e) {
            log.error("Could not deliver event {}", message, e);
        }
    }

    /// @param message `number/total/id/text`, where the texts of all the messages make up the event
    /// @return The event, if this was the last of its messages
    private Optional<String> join(String message) {
        var fields = message.split("/", 4);
        if (fields[0].equals("1")) {
            event.setLength(0);
        }
        event.append(fields[3]);
        return fields[0].equals(fields[1]) ? Optional.of(event.toString()) : Optional.empty();
    }

    private void deliver(StorageEvent storageEvent) {
        subscribers.forEach(subscriber -> subscriber.accept(storageEvent));
    }

    @FunctionalInterface
    private interface Listening extends AutoCloseable {
        @Override
        void close() throws SQLException;
    }
}
