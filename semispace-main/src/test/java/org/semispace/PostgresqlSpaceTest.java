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

package org.semispace;

import module java.base;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.semispace.exception.SemiSpaceUsageException;
import org.semispace.serializer.jackson.JacksonSerializer;
import org.semispace.spi.SpaceStorage;
import org.semispace.storage.postgresql.PostgresqlStorage;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.SQLException;

/// Two spaces with a storage each, which only have the database in common, as when they are on different servers. Needs
/// Docker.
class PostgresqlSpaceTest extends DistributedSpaceContract {

    private static final PostgreSQLContainer POSTGRESQL = new PostgreSQLContainer("postgres:19-alpine");

    private static HikariDataSource dataSource;

    @BeforeAll
    static void startDatabase() throws Exception {
        POSTGRESQL.start();
        var config = new HikariConfig();
        config.setJdbcUrl(POSTGRESQL.getJdbcUrl());
        config.setUsername(POSTGRESQL.getUsername());
        config.setPassword(POSTGRESQL.getPassword());
        dataSource = new HikariDataSource(config);
        try (var script = ClassLoader.getSystemResourceAsStream("META-INF/semispace/postgresql.sql")) {
            execute(new String(Objects.requireNonNull(script).readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @AfterAll
    static void stopDatabase() {
        dataSource.close();
        POSTGRESQL.stop();
    }

    private static void execute(String sql) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @BeforeEach
    void removeElements() throws SQLException {
        execute("TRUNCATE semispace_entry");
    }

    @Override
    SpaceStorage createStorage() {
        return new PostgresqlStorage(dataSource);
    }

    @Override
    Clock clock() {
        return Clock.systemUTC();
    }

    @Override
    void letTimePass(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    int quantity() {
        return 200;
    }

    @Test
    void serializerWithAnotherFormatThanJsonIsRefused() {
        try (var storage = createStorage()) {
            var xml = JacksonSerializer.allowingXml("org.semispace");

            var refused = assertThrows(SemiSpaceUsageException.class, () -> new SemiSpace(xml, null, storage));

            assertEquals(
                    "PostgresqlStorage does not support application/xml, which is what JacksonSerializer creates.",
                    refused.getMessage());
        }
    }
}
