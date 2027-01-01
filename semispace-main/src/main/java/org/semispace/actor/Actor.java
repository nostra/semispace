/*
 * ============================================================================
 *
 *  File:     Actor.java
 *----------------------------------------------------------------------------
 *
 * Copyright 2008 Erlend Nossum
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 *  Description:  See javadoc below
 *
 *  Created:      Jul 19, 2008
 * ============================================================================
 */

package org.semispace.actor;

import java.util.Objects;
import java.util.UUID;

/**
 * Sends and receives messages through an {@link ActorHub}, from it is registered until it is unregistered.
 */
public abstract class Actor {
    private static final long DEFAULT_MESSAGE_DURATION_MS = 1000;

    private final Long actorId = UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    private final ActorHub hub;
    private final long messageDurationMs;

    /**
     * Messages from this actor live for one second.
     */
    protected Actor(ActorHub hub) {
        this(hub, DEFAULT_MESSAGE_DURATION_MS);
    }

    /**
     * @param messageDurationMs How long messages from this actor live in the space, in milliseconds
     */
    protected Actor(ActorHub hub, long messageDurationMs) {
        this.hub = Objects.requireNonNull(hub, "hub");
        this.messageDurationMs = messageDurationMs;
    }

    /**
     * Start receiving messages. If called by a constructor, it must be the last thing it does.
     */
    public final void register() {
        hub.register(this);
    }

    /**
     * Stop receiving messages. Does nothing if the actor is not registered.
     */
    public final void unregister() {
        hub.unregister(this);
    }

    /**
     * Send to actors with a template which matches the payload: all which read, and one of those which take.
     * Use this to start a dialog, when the destination is <b>unknown</b>.
     */
    public void send(Object payload) {
        Objects.requireNonNull(payload, "payload");
        hub.send(ActorMessage.ofPayload(actorId, payload), messageDurationMs);
    }

    /**
     * Send to one particular actor. This is the <b>regular</b> method.
     *
     * @param destinationId When replying to a message, this is its originatorId
     */
    public void send(Long destinationId, Object payload) {
        Objects.requireNonNull(destinationId, "destinationId. Use the originatorId of the message when replying");
        Objects.requireNonNull(payload, "payload");
        hub.send(ActorMessage.toAddress(destinationId, actorId, payload), messageDurationMs);
    }

    public Long getActorId() {
        return actorId;
    }

    /**
     * Payloads to <b>take</b>. Only one actor gets each message. Called when the actor is registered.
     */
    public Object[] getTakeTemplates() {
        return new Object[0];
    }

    /**
     * Payloads to <b>read</b>. All actors with a matching template get the message, unless an actor on another server
     * takes it first. Called when the actor is registered.
     */
    public Object[] getReadTemplates() {
        return new Object[0];
    }

    /**
     * Receive a message which either matches a template, or is addressed to this actor. Check the type of each message,
     * as others can send anything to the address. Can be called by several threads at the same time.
     */
    public abstract void receive(ActorMessage msg);
}
