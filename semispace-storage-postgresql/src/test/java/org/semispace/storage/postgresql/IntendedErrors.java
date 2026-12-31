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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.slf4j.LoggerFactory;

/// For tests which cause errors on purpose. Nothing is logged about them until all storages of the test are closed.
class IntendedErrors implements BeforeEachCallback, AfterEachCallback {

    /// The connection pool also tells about broken connections.
    private static final List<String> LOGGERS = List.of(EventReceiver.class.getName(), "com.zaxxer.hikari.pool.ProxyConnection");

    @Override
    public void beforeEach(ExtensionContext context) {
        setLevel(Level.OFF);
    }

    /// Without levels of their own, the loggers have the level of the root logger.
    @Override
    public void afterEach(ExtensionContext context) {
        setLevel(null);
    }

    private static void setLevel(Level level) {
        LOGGERS.forEach(name -> ((Logger) LoggerFactory.getLogger(name)).setLevel(level));
    }
}
