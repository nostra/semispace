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

package org.semispace.storage.memory;

import module java.base;

import org.junit.jupiter.api.Test;

import org.semispace.spi.SerializedObject;
import org.semispace.spi.SpaceStorage;
import org.semispace.storage.tests.SpaceStorageContract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SuppressWarnings("NonAtomicOperationOnVolatileField")
class MemoryStorageTest extends SpaceStorageContract {

    private volatile Instant now = Instant.EPOCH;

    @Override
    protected SpaceStorage createStorage() {
        return new MemoryStorage(() -> now);
    }

    @Override
    protected void letTimePass(Duration duration) {
        now = now.plus(duration);
    }

    @Test
    void entryIsAliveAtTheLastMomentOfItsLease() {
        try (var storage = createStorage()) {
            storage.insert("orders", Map.of(), new SerializedObject("Order", "{}"), Duration.ofMillis(100));

            letTimePass(Duration.ofMillis(100));
            assertEquals(0, storage.removeExpired());
            assertTrue(storage.find("orders", Map.of()).isPresent());

            letTimePass(Duration.ofNanos(1));
            assertTrue(storage.find("orders", Map.of()).isEmpty());
            assertEquals(1, storage.removeExpired());
        }
    }
}
