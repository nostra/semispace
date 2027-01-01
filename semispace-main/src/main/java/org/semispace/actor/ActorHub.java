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

import org.semispace.SemiEventListener;
import org.semispace.SemiLease;
import org.semispace.SemiSpace;
import org.semispace.SemiSpaceInterface;
import org.semispace.event.SemiAvailabilityEvent;
import org.semispace.exception.ActorException;
import org.semispace.exception.SemiSpaceUsageException;
import org.semispace.internal.SpaceKey;
import org.semispace.spi.StoredEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static java.util.Objects.requireNonNull;

/// Delivers messages to its actors. Each server has a hub of its own, and actors in different
/// hubs reach each other when the spaces have the same storage.
public final class ActorHub {

    private static final Logger log = LoggerFactory.getLogger(ActorHub.class);

    /// Listeners are removed when the actors are unregistered.
    private static final long FOREVER_MS = SemiSpace.ONE_DAY * 365 * 10;

    private final SemiSpace space;

    private final Map<Long, Member> members = new ConcurrentHashMap<>();

    /// Listens once for each type of payload, no matter how many actors want it.
    private final Map<String, SemiLease> payloadTypes = new HashMap<>();

    /// Actors may be slow, and must not occupy the threads of the space.
    private final ExecutorService pool =
        new ThreadPoolExecutor(0, Integer.MAX_VALUE, 5, TimeUnit.SECONDS, new SynchronousQueue<>());

    private final RandomGenerator random = new Random();

    /// @param space As given by [SemiSpace#retrieveSpace()]
    public ActorHub(SemiSpaceInterface space) {
        if (!(requireNonNull(space, "space") instanceof SemiSpace semiSpace)) {
            throw new SemiSpaceUsageException("Actors need a SemiSpace, and not " + space.getClass().getName());
        }
        this.space = semiSpace;
    }

    synchronized void register(Actor actor) {
        if (members.containsKey(actor.getActorId())) {
            throw new SemiSpaceUsageException(actor + " is already registered");
        }
        // Each message to the address gives an event, so it does not matter which of them is taken
        var address = ActorMessage.withAddress(actor.getActorId());
        var addressed = listen(address, _ -> take(address).ifPresent(message -> deliver(actor, message)));
        var member = new Member(actor, keysOf(actor.getReadTemplates()), keysOf(actor.getTakeTemplates()), addressed);
        members.put(actor.getActorId(), member);
        member.payloadTypes().forEach(type -> payloadTypes.computeIfAbsent(type,
            _ -> listen(ActorMessage.withPayloadType(type), this::receiveByPayload)));
    }

    synchronized void unregister(Actor actor) {
        var member = members.remove(actor.getActorId());
        if (member != null) {
            member.addressed().cancel();
            var wanted = members.values().stream().flatMap(Member::payloadTypes).collect(Collectors.toSet());
            member.payloadTypes()
                .distinct()
                .filter(type -> !wanted.contains(type))
                .forEach(type -> Optional.ofNullable(payloadTypes.remove(type)).ifPresent(SemiLease::cancel));
        }
    }

    void send(ActorMessage message, long durationMs) {
        if (!members.containsKey(message.originatorId())) {
            throw new SemiSpaceUsageException("The actor must be registered before it can send");
        }
        space.write(message, durationMs);
    }

    private static List<SpaceKey> keysOf(Object[] templates) {
        return Stream.of(templates).map(SpaceKey::of).toList();
    }

    private SemiLease listen(ActorMessage template, Consumer<SemiAvailabilityEvent> receiver) {
        SemiEventListener<SemiAvailabilityEvent> listener = event -> pool.execute(() -> attempt(() -> receiver.accept(event)));
        return space.notify(template, listener, FOREVER_MS).getLease();
    }

    /// The message is found by its id, as others can have the same type of payload.
    private void receiveByPayload(SemiAvailabilityEvent event) {
        space.findById(event.getId()).ifPresent(entry -> {
            var message = open(entry);
            var payload = SpaceKey.of(message.payload());
            actorsWith(Member::reads, payload).forEach(actor -> deliver(actor, open(entry)));

            var takers = actorsWith(Member::takes, payload);
            if (!takers.isEmpty()) {
                // Only one hub succeeds, as the message id is unique
                take(ActorMessage.withMessageId(requireNonNull(message.getMessageId(), "messageId")))
                    .ifPresent(taken -> deliver(takers.get(random.nextInt(takers.size())), taken));
            }
        });
    }

    private Optional<ActorMessage> take(ActorMessage template) {
        return Optional.ofNullable(space.takeIfExists(template));
    }

    /// Each actor gets a copy of its own.
    private ActorMessage open(StoredEntry entry) {
        return space.getSerializer().deserialize(entry.content(), ActorMessage.class);
    }

    private List<Actor> actorsWith(Function<Member, List<SpaceKey>> templates, SpaceKey payload) {
        return members.values().stream()
            .filter(member -> templates.apply(member).stream()
                .anyMatch(template -> template.matches(payload.group(), payload.properties())))
            .map(Member::actor)
            .toList();
    }

    private void deliver(Actor actor, ActorMessage message) {
        Runnable delivery = () -> attempt(() -> actor.receive(message));
        if (actor.getClass().isAnnotationPresent(SwingActor.class)) {
            invokeOnSwingEventThread(delivery);
        } else {
            pool.execute(delivery);
        }
    }

    /// Nobody examines the outcome, so failures must be logged in order to be noticed.
    private static void attempt(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            log.error("Could not deliver message to actor. The message is lost if it was taken from the space.", e);
        }
    }

    /// Uses reflection, so that java.desktop is only needed by those who have a [SwingActor].
    private static void invokeOnSwingEventThread(Runnable task) {
        try {
            Class.forName("java.awt.EventQueue").getMethod("invokeLater", Runnable.class).invoke(null, task);
        } catch (ReflectiveOperationException e) {
            throw new ActorException("@SwingActor needs the module java.desktop", e);
        }
    }

    /// @param addressed Lease of the listener for messages to the address of the actor
    private record Member(Actor actor, List<SpaceKey> reads, List<SpaceKey> takes, SemiLease addressed) {

        Stream<String> payloadTypes() {
            return Stream.concat(reads.stream(), takes.stream()).map(SpaceKey::group);
        }
    }
}
