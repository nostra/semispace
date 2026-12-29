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

package org.semispace.admin;

import module java.base;

import org.junit.jupiter.api.Test;
import org.semispace.ClockAdmin;
import org.semispace.MutableClock;
import org.semispace.NameValueQuery;
import org.semispace.SemiSpace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SemiSpaceAdminTest {

    private final MutableClock clock = new MutableClock(Instant.ofEpochMilli(1_000));

    private final SemiSpace space = ClockAdmin.spaceWith(clock);

    private final SemiSpaceAdmin admin = new SemiSpaceAdmin(space, clock);

    @Test
    void timeFollowsClock() {
        assertEquals(1_000, admin.calculateTime());

        clock.advance(Duration.ofMillis(5));

        assertEquals(1_005, admin.calculateTime());
    }

    @Test
    void initializationDoesNotUseTheSpace() {
        assertFalse(admin.hasBeenInitialized());

        admin.performInitialization();
        // Does no harm the second time
        admin.performInitialization();
        admin.removeShutDownHook();

        assertTrue(admin.hasBeenInitialized());
        assertEquals(0, space.numberOfWrite());
        assertEquals(0, space.numberOfMissedRead() + space.numberOfMissedTake());
    }

    @Test
    void harvestRemovesExpiredElements() {
        space.write(new NameValueQuery(), 100);
        clock.advance(Duration.ofMillis(101));

        new PeriodicHarvest(admin).harvest();

        assertEquals(0, space.numberOfSpaceElements());
    }
}
