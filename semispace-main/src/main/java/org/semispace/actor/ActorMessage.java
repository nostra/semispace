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

import java.util.UUID;

/**
 * What an actor sends to another. Sent either to an address, or to those who want the type of payload.
 */
public class ActorMessage {
    private String messageId;
    private String payloadType;
    private Long originatorId;
    private Long address;
    private Object payload;

    /**
     * To actors with a template which matches the payload.
     */
    static ActorMessage ofPayload(Long originatorId, Object payload) {
        ActorMessage message = withPayloadType(payload.getClass().getName());
        message.messageId = UUID.randomUUID().toString();
        message.originatorId = originatorId;
        message.payload = payload;
        return message;
    }

    /**
     * To one particular actor.
     */
    static ActorMessage toAddress(Long address, Long originatorId, Object payload) {
        ActorMessage message = withAddress(address);
        message.originatorId = originatorId;
        message.payload = payload;
        return message;
    }

    static ActorMessage withMessageId(String messageId) {
        ActorMessage template = new ActorMessage();
        template.messageId = messageId;
        return template;
    }

    static ActorMessage withPayloadType(String payloadType) {
        ActorMessage template = new ActorMessage();
        template.payloadType = payloadType;
        return template;
    }

    static ActorMessage withAddress(Long address) {
        ActorMessage template = new ActorMessage();
        template.address = address;
        return template;
    }

    /**
     * Identifies a message without an address, so that it is taken by one actor only. Used by the framework.
     */
    public String getMessageId() {
        return messageId;
    }

    /**
     * Class name of the payload, when the message has no address. Used by the framework.
     */
    public String getPayloadType() {
        return payloadType;
    }

    /**
     * The payload of this message
     */
    public Object getPayload() {
        return payload;
    }

    public void setPayload(Object payload) {
        this.payload = payload;
    }

    /**
     * The destination actor for the message. Should <b>not</b> be used
     * for purposes outside the framework. This method is public in
     * order to get the space to pick it up.
     */
    public Long getAddress() {
        return address;
    }

    /**
     * Sender of the message. This is the value you would use
     * to reply to when using the space.
     */
    public Long getOriginatorId() {
        return originatorId;
    }

    public void setOriginatorId(Long originatorId) {
        this.originatorId = originatorId;
    }

    /**
     * Use this method to figure out if the payload is of a certain type.
     */
    public boolean isOfType(Class<?> clazz) {
        return clazz.isInstance(payload);
    }

    public void setAddress(Long whichActorToSendTo) {
        address = whichActorToSendTo;
    }
}
