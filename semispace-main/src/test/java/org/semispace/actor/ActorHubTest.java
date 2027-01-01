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

package org.semispace.actor;

import module java.base;

import org.junit.jupiter.api.Test;
import org.semispace.Await;
import org.semispace.ClockAdmin;
import org.semispace.FieldHolder;
import org.semispace.SemiSpace;
import org.semispace.actor.CollectingActor.Received;
import org.semispace.exception.SemiSpaceUsageException;
import org.semispace.internal.SpaceKey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.semispace.actor.CollectingActor.holderOf;
import static org.semispace.actor.CollectingActor.reading;
import static org.semispace.actor.CollectingActor.sending;
import static org.semispace.actor.CollectingActor.taking;

class ActorHubTest {

    private static final int QUANTITY = 100;

    private final SemiSpace space = ClockAdmin.spaceWith(Clock.systemUTC());

    private final ActorHub hub = new ActorHub(space);

    @Test
    void readerAndTakerGetEachMessageOnceWithItsOriginator() {
        var reader = reading(hub, holderOf(null));
        var taker = taking(hub, holderOf(null));

        var expected = IntStream.range(0, QUANTITY)
            .mapToObj(number -> sendFromNewActor("" + number))
            .collect(Collectors.toSet());

        assertReceives(expected, reader);
        assertReceives(expected, taker);
    }

    @Test
    void onlyOneTakerGetsTheMessage() {
        var takers = Stream.generate(() -> taking(hub, holderOf(null))).limit(3).toList();

        IntStream.range(0, QUANTITY).forEach(number -> sendFromNewActor("" + number));
        Await.until("messages to be taken", () -> countOf(takers) >= QUANTITY && space.numberOfTake() >= QUANTITY);

        assertEquals(QUANTITY, takers.stream().flatMap(taker -> taker.received().stream()).distinct().count());
        assertEquals(QUANTITY, countOf(takers));
        assertEquals(QUANTITY, space.numberOfTake());
    }

    @Test
    void fieldsOfTheTemplateMustMatchThePayload() {
        var takesA = taking(hub, holderOf("A"));
        var takesB = taking(hub, holderOf("B"));

        sendFromNewActor("C");
        var b = sendFromNewActor("B");
        var a = sendFromNewActor("A");

        assertReceives(Set.of(a), takesA);
        assertReceives(Set.of(b), takesB);
        var remaining = ActorMessage.withPayloadType(FieldHolder.class.getName());
        assertEquals("C", ((FieldHolder) space.takeIfExists(remaining).payload()).getFieldA(), "Nobody wants it");
    }

    @Test
    void replyGoesToTheOriginator() {
        var asking = sending(hub);
        var other = sending(hub);
        var answering = taking(hub, holderOf(null));

        asking.send(holderOf("question"));
        Await.until("question", () -> !answering.received().isEmpty());
        answering.send(answering.received().getFirst().originatorId(), holderOf("answer"));

        assertReceives(Set.of(new Received("answer", answering.getActorId())), asking);
        assertEquals(List.of(), other.received());
    }

    @Test
    void unregisteredActorHasNoListeners() {
        var first = taking(hub, holderOf(null));
        var second = taking(hub, holderOf(null));
        assertEquals(3, space.numberOfNumberOfListeners(), "One for each address, and one for the type of payload");

        first.unregister();
        first.unregister();
        assertEquals(2, space.numberOfNumberOfListeners());
        assertThrows(SemiSpaceUsageException.class, () -> first.send(holderOf("A")));

        second.unregister();
        assertEquals(0, space.numberOfNumberOfListeners());
    }

    @Test
    void actorIsOnlyRegisteredOnce() {
        var actor = sending(hub);

        assertThrows(SemiSpaceUsageException.class, actor::register);
    }

    @Test
    void messageIsOfTheTypeOfItsPayloadAndItsSuperclasses() {
        var message = ActorMessage.toAddress(1L, 2L, 3);

        assertTrue(message.isOfType(Integer.class));
        assertTrue(message.isOfType(Number.class));
        assertFalse(message.isOfType(Long.class));
    }

    @Test
    void onlyWhatTheHubSearchesForIsSearchable() {
        var message = ActorMessage.ofPayload(1L, holderOf("A"));

        assertEquals(Set.of("messageId", "payloadType"), SpaceKey.of(message).properties().keySet());
    }

    @Test
    void swingActorReceivesOnTheSwingThread() throws Exception {
        var thread = new CompletableFuture<String>();
        var actor = new ThreadReportingActor(hub, thread);
        actor.register();

        actor.send(actor.getActorId(), holderOf("A"));

        assertTrue(thread.get(10, TimeUnit.SECONDS).startsWith("AWT-EventQueue"));
    }

    @SwingActor
    private static final class ThreadReportingActor extends Actor {

        private final CompletableFuture<String> thread;

        private ThreadReportingActor(ActorHub hub, CompletableFuture<String> thread) {
            super(hub);
            this.thread = thread;
        }

        @Override
        public void receive(ActorMessage msg) {
            thread.complete(Thread.currentThread().getName());
        }
    }

    private static int countOf(List<CollectingActor> actors) {
        return actors.stream().mapToInt(actor -> actor.received().size()).sum();
    }

    private static void assertReceives(Set<Received> expected, CollectingActor actor) {
        Await.until("messages", () -> actor.received().size() >= expected.size());
        assertEquals(expected, Set.copyOf(actor.received()));
        assertEquals(expected.size(), actor.received().size());
    }

    private Received sendFromNewActor(String value) {
        var sender = sending(hub);
        sender.send(holderOf(value));
        return new Received(value, sender.getActorId());
    }
}
