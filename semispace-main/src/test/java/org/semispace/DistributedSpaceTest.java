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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/// Two spaces which share elements, but have an admin each.
class DistributedSpaceTest {

    private static final int QUANTITY = 2000;

    private final Clock clock = new MutableClock(Instant.EPOCH);

    private final HolderContainer shared = new HolderContainer();

    private final SemiSpace here = ClockAdmin.spaceWith(clock, shared);

    private final SemiSpace there = ClockAdmin.spaceWith(clock, shared);

    @Test
    void elementIsTakenFromBoth() {
        here.write(query(), 1000);

        assertNotNull(here.readIfExists(query()));
        assertNotNull(there.readIfExists(query()));
        assertNotNull(there.takeIfExists(query()));
        assertNull(here.readIfExists(query()));
    }

    @Test
    void blockingTakeIsWokenByElementWrittenElsewhere() throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var taken = executor.submit(() -> there.take(query(), 5000));
            Await.until("first search", () -> there.numberOfMissedTake() > 0);

            here.write(query(), 1000);

            assertNotNull(taken.get());
        }
    }

    @Test
    void eachElementIsTakenOnce() throws Exception {
        IntStream.range(0, QUANTITY).forEach(_ -> here.write(query(), 1000));

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var takenHere = executor.submit(() -> takeAll(here));
            var takenThere = executor.submit(() -> takeAll(there));

            assertEquals(QUANTITY, takenHere.get() + takenThere.get());
        }
    }

    private static long takeAll(SemiSpace space) {
        return Stream.generate(() -> space.takeIfExists(query()))
            .takeWhile(Objects::nonNull)
            .count();
    }

    private static NameValueQuery query() {
        var query = new NameValueQuery();
        query.name = "distributed";
        return query;
    }
}
