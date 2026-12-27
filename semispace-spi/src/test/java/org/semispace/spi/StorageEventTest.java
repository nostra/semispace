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

package org.semispace.spi;

import module java.base;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StorageEventTest {

    private static final SerializedObject CONTENT = new SerializedObject("org.example.Order", "{}");

    @Test
    void eventDescribesEntry() {
        var entry = new StoredEntry(7, "orders", Map.of("name", "a"), CONTENT, Instant.EPOCH);

        assertEquals(
            new StorageEvent(StorageEvent.Kind.TAKEN, 7, "orders", Map.of("name", "a"), Instant.EPOCH),
            StorageEvent.of(StorageEvent.Kind.TAKEN, entry));
    }

    @Test
    void entryIsNotAffectedByLaterChangesToSearchMap() {
        var searchMap = new HashMap<>(Map.of("name", "a"));
        var entry = new StoredEntry(7, "orders", searchMap, CONTENT, Instant.EPOCH);
        searchMap.put("name", "b");

        assertEquals(Map.of("name", "a"), entry.searchMap());
        assertThrows(UnsupportedOperationException.class, () -> entry.searchMap().clear());
    }
}
