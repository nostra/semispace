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

import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;

import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.semispace.exception.SemiSpaceInternalException;
import org.semispace.spi.StorageEvent;

import static java.util.Objects.requireNonNull;

/// Receives the events which all storages with the same table send, including the one which owns this receiver. It has a
/// connection and a thread of its own.
final class EventReceiver implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(EventReceiver.class);

    /// How long it can take to close. Events are received at once, and nothing is sent to the database while waiting.
    private static final int WAIT_MS = 200;

    private final Connection connection;

    private final List<Consumer<StorageEvent>> subscribers = new CopyOnWriteArrayList<>();

    private final Thread thread = Thread.ofPlatform().daemon().name("semispace-postgresql-events").unstarted(this::receive);

    private volatile boolean closed;

    private EventReceiver(Connection connection) {
        this.connection = connection;
    }

    /// Events sent after this method has returned, are received.
    static EventReceiver open(DataSource dataSource) {
        try {
            var connection = dataSource.getConnection();
            try {
                listen(connection);
            } catch (SQLException e) {
                connection.close();
                throw e;
            }
            var receiver = new EventReceiver(connection);
            receiver.thread.start();
            return receiver;
        } catch (SQLException e) {
            throw new SemiSpaceInternalException("Could not listen for events. Does the table semispace_entry exist?", e);
        }
    }

    void subscribe(Consumer<StorageEvent> subscriber) {
        subscribers.add(requireNonNull(subscriber, "subscriber"));
    }

    @Override
    public void close() {
        closed = true;
        try {
            thread.join();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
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

    private void receive() {
        try (connection) {
            var notifications = connection.unwrap(PGConnection.class);
            while (!closed) {
                for (var notification : notifications.getNotifications(WAIT_MS)) {
                    deliver(notification.getParameter());
                }
            }
            stopListening();
        } catch (SQLException e) {
            log.error("Lost the connection which receives events. Listeners are no longer notified.", e);
        }
    }

    /// The connection may be used by others, if it is from a pool.
    private void stopListening() throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("UNLISTEN *");
        }
    }

    /// The thread must survive a failing subscriber, as there will be more events.
    private void deliver(String message) {
        try {
            var event = JsonConverter.readEvent(message);
            subscribers.forEach(subscriber -> subscriber.accept(event));
        } catch (RuntimeException e) {
            log.error("Could not deliver event {}", message, e);
        }
    }
}
