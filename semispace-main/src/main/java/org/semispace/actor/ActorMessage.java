/*
 * ============================================================================
 *
 *  File:     ActorMessage.java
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

import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * What an actor sends to another. Sent either to an address, or to those who want the type of payload.
 * <p>
 * The space only searches what has a getter. The payload has none, as it can be large.
 * <p>
 * A message from an actor always has an originatorId and a payload. They are only null in the templates which
 * {@link ActorHub} searches with. Therefore the record is {@link NullUnmarked}, so that those who receive a message are
 * not warned about them.
 *
 * @param messageId    Identifies a message without an address, so that it is taken by one actor only
 * @param payloadType  Class name of the payload, when the message has no address
 * @param address      The actor which shall have the message, if it is sent to one in particular
 * @param originatorId Sender of the message, which is who to reply to
 * @param payload      What is sent
 */
@NullUnmarked
public record ActorMessage(
    @Nullable String messageId,
    @Nullable String payloadType,
    @Nullable Long address,
    Long originatorId,
    Object payload
) {

    /**
     * To actors with a template which matches the payload.
     */
    static ActorMessage ofPayload(Long originatorId, Object payload) {
        return new ActorMessage(UUID.randomUUID().toString(), payload.getClass().getName(), null, originatorId, payload);
    }

    /**
     * To one particular actor.
     */
    static ActorMessage toAddress(Long address, Long originatorId, Object payload) {
        return new ActorMessage(null, null, address, originatorId, payload);
    }

    static ActorMessage withMessageId(String messageId) {
        return new ActorMessage(messageId, null, null, null, null);
    }

    static ActorMessage withPayloadType(String payloadType) {
        return new ActorMessage(null, payloadType, null, null, null);
    }

    static ActorMessage withAddress(Long address) {
        return new ActorMessage(null, null, address, null, null);
    }

    /**
     * Makes it searchable.
     */
    public @Nullable String getMessageId() {
        return messageId;
    }

    /**
     * Makes it searchable.
     */
    @SuppressWarnings("unused")
    public @Nullable String getPayloadType() {
        return payloadType;
    }

    /**
     * Makes it searchable.
     */
    public @Nullable Long getAddress() {
        return address;
    }

    /**
     * Use this method to figure out if the payload is of a certain type.
     */
    public boolean isOfType(Class<?> clazz) {
        return clazz.isInstance(payload);
    }
}
