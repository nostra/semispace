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
import org.semispace.event.SemiAvailabilityEvent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeparateSpacesTest {

    private final MutableClock clock = new MutableClock(Instant.EPOCH);

    private final SemiSpace space = ClockAdmin.spaceWith(clock);

    private final SemiSpace other = ClockAdmin.spaceWith(new MutableClock(Instant.EPOCH));

    @Test
    void elementsAreNotShared() {
        space.write(query("a"), 1000);

        assertNull(other.readIfExists(query("a")));
        assertNotNull(space.readIfExists(query("a")));
    }

    @Test
    void eventsAreNotShared() throws InterruptedException {
        var notified = new CountDownLatch(1);
        var notifiedByOther = new AtomicInteger();
        SemiEventListener<SemiAvailabilityEvent> listener = _ -> notified.countDown();
        SemiEventListener<SemiAvailabilityEvent> otherListener = _ -> notifiedByOther.incrementAndGet();
        space.notify(query("a"), listener, 1000);
        other.notify(query("a"), otherListener, 1000);

        space.write(query("a"), 1000);

        assertTrue(notified.await(2, TimeUnit.SECONDS));
        assertEquals(0, notifiedByOther.get());
    }

    @Test
    void timeIsNotShared() {
        space.write(query("a"), 1000);
        other.write(query("a"), 1000);

        clock.advance(Duration.ofDays(1));

        assertNull(space.readIfExists(query("a")));
        assertNotNull(other.readIfExists(query("a")));
    }

    private static NameValueQuery query(String name) {
        var query = new NameValueQuery();
        query.name = name;
        return query;
    }
}
