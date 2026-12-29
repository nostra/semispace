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
import static org.junit.jupiter.api.Assertions.assertTrue;

/// Elements and listeners are alive at the last millisecond of their lifetime, and have expired at the next.
class ExpiryTest {

    private final MutableClock clock = new MutableClock(Instant.EPOCH);

    private final SemiSpace space = ClockAdmin.spaceWith(clock);

    @Test
    void elementIsFoundUntilItExpires() {
        space.write(query(), 100);

        advanceMs(100);
        assertNotNull(space.readIfExists(query()));

        advanceMs(1);
        assertNull(space.readIfExists(query()));
    }

    @Test
    void renewedElementLivesFromTimeOfRenewal() {
        var lease = space.write(query(), 100);

        advanceMs(60);
        assertTrue(lease.renew(100));

        advanceMs(100);
        assertNotNull(space.readIfExists(query()));

        advanceMs(1);
        assertNull(space.readIfExists(query()));
    }

    @Test
    void onlyExpiredElementIsHarvested() {
        space.write(query(), 100);

        advanceMs(100);
        space.harvest();
        assertEquals(1, space.numberOfSpaceElements());

        advanceMs(1);
        space.harvest();
        assertEquals(0, space.numberOfSpaceElements());
    }

    @Test
    void onlyExpiredListenerIsHarvested() {
        space.notify(query(), _ -> { }, 100);

        advanceMs(100);
        space.harvest();
        assertEquals(1, space.numberOfNumberOfListeners());

        advanceMs(1);
        space.harvest();
        assertEquals(0, space.numberOfNumberOfListeners());
    }

    private void advanceMs(long ms) {
        clock.advance(Duration.ofMillis(ms));
    }

    private static NameValueQuery query() {
        var query = new NameValueQuery();
        query.name = "expiry";
        return query;
    }
}
