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
import org.semispace.MutableClock;
import org.semispace.serializer.jackson.JacksonSerializer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AdminClockTest {

    private final MutableClock clock = new MutableClock(Instant.ofEpochMilli(1_000));

    @Test
    void timeFollowsClock() {
        var admin = new SemiSpaceAdmin(new JunitSpace(), new JacksonSerializer(), clock);
        assertEquals(1_000, admin.calculateTime());

        clock.advance(Duration.ofMillis(5));

        assertEquals(1_005, admin.calculateTime());
    }

    @Test
    void presenceOfMasterIsCheckedAtMostEverySecondMinute() {
        var checks = new AtomicInteger();
        var admin = new SemiSpaceAdmin(new JunitSpace(), new JacksonSerializer(), clock) {
            @Override
            protected IdentifyAdminQuery populateListOfAllSpaces(List<IdentifyAdminQuery> admins) {
                checks.incrementAndGet();
                return new IdentifyAdminQuery();
            }
        };
        var harvester = new ScheduledSemiSpaceHarvester(admin);

        clock.advance(Duration.ofSeconds(119));
        harvester.run();
        assertEquals(0, checks.get());

        clock.advance(Duration.ofSeconds(1));
        harvester.run();
        harvester.run();
        assertEquals(1, checks.get());

        clock.advance(Duration.ofMinutes(2));
        harvester.run();
        assertEquals(2, checks.get());
    }
}
