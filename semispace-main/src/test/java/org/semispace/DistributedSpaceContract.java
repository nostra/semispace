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
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.semispace.actor.ActorHub;
import org.semispace.actor.CollectingActor;
import org.semispace.event.SemiAvailabilityEvent;
import org.semispace.event.SemiEvent;
import org.semispace.event.SemiExpirationEvent;
import org.semispace.event.SemiRenewalEvent;
import org.semispace.event.SemiTakenEvent;
import org.semispace.spi.SpaceStorage;

import java.lang.reflect.Proxy;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

/// Two spaces which have the same elements, but an admin each. Extend it in a test for each storage.
abstract class DistributedSpaceContract {

    /// Longer than any of the tests take
    private static final long LONG_MS = 60_000;

    private static final long SHORT_MS = 500;

    private static final int MESSAGES = 100;

    private SpaceStorage storageThere;

    private SpaceStorage storageHere;

    private SemiSpace here;

    private SemiSpace there;

    private static Queue<SemiEvent> listenTo(SemiSpace space) {
        var events = new ConcurrentLinkedQueue<SemiEvent>();
        space.notify(query(), event -> events.add(event), LONG_MS);
        return events;
    }

    /// Closes the thread pool of the space, as that waits until all notifications are done.
    private static void assertEvents(Map<Class<?>, Long> expected, SemiSpace space, Queue<SemiEvent> events) {
        var quantity = expected.values().stream().mapToLong(Long::longValue).sum();
        Await.until("events", () -> events.size() >= quantity);
        space.getAdmin().getThreadPool().close();
        assertEquals(expected, events.stream().collect(groupingBy(SemiEvent::getClass, counting())));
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

    /// The storage, as it is for a space which has lost its connection to the events.
    private static SpaceStorage withoutEvents(SpaceStorage storage) {
        return (SpaceStorage) Proxy.newProxyInstance(
                SpaceStorage.class.getClassLoader(),
                new Class<?>[]{SpaceStorage.class},
                (_, method, arguments) -> method.getName().equals("subscribe") ? null : method.invoke(storage, arguments));
    }

    /// @return Storage for one of the spaces. It has the same elements as the others in the same test.
    abstract SpaceStorage createStorage();

    abstract Clock clock();

    abstract void letTimePass(Duration duration);

    /// How many elements to write when they are taken concurrently.
    abstract int quantity();

    @BeforeEach
    void createSpaces() {
        storageHere = createStorage();
        storageThere = createStorage();
        here = ClockAdmin.spaceWith(clock(), storageHere);
        there = ClockAdmin.spaceWith(clock(), storageThere);
    }

    @AfterEach
    void closeStorages() {
        storageHere.close();
        storageThere.close();
    }

    @Test
    void elementIsTakenFromBoth() {
        here.write(query(), LONG_MS);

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

            here.write(query(), LONG_MS);

            assertNotNull(taken.get(1, TimeUnit.SECONDS));
        }
    }

    @Test
    void blockingTakeFindsElementWhenEventIsLost() throws Exception {
        var disconnected = ClockAdmin.spaceWith(clock(), withoutEvents(storageThere));
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var taken = executor.submit(() -> disconnected.take(query(), 10_000));
            Await.until("first search", () -> disconnected.numberOfMissedTake() > 0);

            here.write(query(), LONG_MS);

            assertNotNull(taken.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void eachElementIsTakenOnce() throws Exception {
        IntStream.range(0, quantity()).forEach(_ -> here.write(query(), LONG_MS));

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var takenHere = executor.submit(() -> takeAll(here));
            var takenThere = executor.submit(() -> takeAll(there));

            assertEquals(quantity(), takenHere.get() + takenThere.get());
        }
    }

    @Test
    void eachActorMessageIsTakenInOneOfTheHubs() {
        var hubHere = new ActorHub(here);
        var hubThere = new ActorHub(there);
        var takers = List.of(CollectingActor.taking(hubHere, new FieldHolder()), CollectingActor.taking(hubThere, new FieldHolder()));
        var expected = IntStream.range(0, MESSAGES).mapToObj(number -> {
            var sender = CollectingActor.sending(hubHere);
            sender.send(CollectingActor.holderOf("" + number));
            return new CollectingActor.Received("" + number, sender.getActorId());
        }).collect(Collectors.toSet());

        Supplier<List<CollectingActor.Received>> received = () -> takers.stream().flatMap(taker -> taker.received().stream()).toList();
        Await.until("messages", () -> received.get().size() >= MESSAGES);

        assertEquals(expected, Set.copyOf(received.get()));
        assertEquals(MESSAGES, received.get().size());
        assertEquals(MESSAGES, here.numberOfTake() + there.numberOfTake());
    }

    @Test
    void listenerIsNotifiedOfElementWrittenElsewhere() {
        var events = listenTo(there);

        here.write(query(), LONG_MS);

        assertEvents(Map.of(SemiAvailabilityEvent.class, 1L), there, events);
    }

    @Test
    void listenersInBothAreNotifiedOnceOfEachEvent() {
        var eventsHere = listenTo(here);
        var eventsThere = listenTo(there);

        here.write(query(), LONG_MS).renew(2 * LONG_MS);
        there.takeIfExists(query());
        there.write(query(), SHORT_MS);
        letTimePass(Duration.ofMillis(SHORT_MS + 1));
        here.harvest();
        there.harvest();

        Map<Class<?>, Long> expected = Map.of(
                SemiAvailabilityEvent.class, 2L,
                SemiRenewalEvent.class, 1L,
                SemiTakenEvent.class, 1L,
                SemiExpirationEvent.class, 1L);
        assertEvents(expected, here, eventsHere);
        assertEvents(expected, there, eventsThere);
    }
}
