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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import org.junit.jupiter.api.Test;
import org.semispace.event.SemiAvailabilityEvent;
import org.semispace.event.SemiEvent;
import org.semispace.event.SemiExpirationEvent;
import org.semispace.event.SemiRenewalEvent;
import org.semispace.event.SemiTakenEvent;
import org.semispace.spi.SpaceStorage;
import org.semispace.storage.memory.MemoryStorage;

import java.lang.reflect.Proxy;

import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

/// Two spaces which share a storage, but have an admin each.
class DistributedSpaceTest {

    private static final int QUANTITY = 2000;

    private final MutableClock clock = new MutableClock(Instant.EPOCH);

    private final SpaceStorage shared = new MemoryStorage(clock);

    private final SemiSpace here = ClockAdmin.spaceWith(clock, shared);

    private final SemiSpace there = ClockAdmin.spaceWith(clock, shared);

    private static Queue<SemiEvent> listenTo(SemiSpace space) {
        var events = new ConcurrentLinkedQueue<SemiEvent>();
        space.notify(query(), event -> events.add(event), 10_000);
        return events;
    }

    /// Closes the thread pool of the space, as that waits until all notifications are done.
    private static Map<Class<?>, Long> countByType(SemiSpace space, Queue<SemiEvent> events) {
        space.getAdmin().getThreadPool().close();
        return events.stream().collect(groupingBy(SemiEvent::getClass, counting()));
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

            assertNotNull(taken.get(1, TimeUnit.SECONDS));
        }
    }

    @Test
    void blockingTakeFindsElementWhenEventIsLost() throws Exception {
        var disconnected = ClockAdmin.spaceWith(clock, withoutEvents(shared));
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var taken = executor.submit(() -> disconnected.take(query(), 10_000));
            Await.until("first search", () -> disconnected.numberOfMissedTake() > 0);

            here.write(query(), 1000);

            assertNotNull(taken.get(5, TimeUnit.SECONDS));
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

    @Test
    void listenerIsNotifiedOfElementWrittenElsewhere() {
        var events = listenTo(there);

        here.write(query(), 1000);

        assertEquals(Map.of(SemiAvailabilityEvent.class, 1L), countByType(there, events));
    }

    @Test
    void listenersInBothAreNotifiedOnceOfEachEvent() {
        var eventsHere = listenTo(here);
        var eventsThere = listenTo(there);

        here.write(query(), 1000).renew(2000);
        there.takeIfExists(query());
        there.write(query(), 1000);
        clock.advance(Duration.ofMillis(1001));
        here.harvest();
        there.harvest();

        var expected = Map.of(
                SemiAvailabilityEvent.class, 2L,
                SemiRenewalEvent.class, 1L,
                SemiTakenEvent.class, 1L,
                SemiExpirationEvent.class, 1L);
        assertEquals(expected, countByType(here, eventsHere));
        assertEquals(expected, countByType(there, eventsThere));
    }

    /// The storage, as it is for a space which has lost its connection to the events.
    private static SpaceStorage withoutEvents(SpaceStorage storage) {
        return (SpaceStorage) Proxy.newProxyInstance(
            SpaceStorage.class.getClassLoader(),
            new Class<?>[]{SpaceStorage.class},
            (_, method, arguments) -> method.getName().equals("subscribe") ? null : method.invoke(storage, arguments));
    }
}
