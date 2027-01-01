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

import org.semispace.FieldHolder;

/// Remembers what it receives, and can send. Is registered from the start.
public final class CollectingActor extends Actor {

    public static CollectingActor reading(ActorHub hub, FieldHolder... templates) {
        return new CollectingActor(hub, templates, new FieldHolder[0]);
    }

    public static CollectingActor taking(ActorHub hub, FieldHolder... templates) {
        return new CollectingActor(hub, new FieldHolder[0], templates);
    }

    public static CollectingActor sending(ActorHub hub) {
        return reading(hub);
    }

    /// Anything, when the value is null
    public static FieldHolder holderOf(String value) {
        var holder = new FieldHolder();
        holder.setFieldA(value);
        return holder;
    }

    private final Object[] reads;

    private final Object[] takes;

    private final List<Received> received = new CopyOnWriteArrayList<>();

    private CollectingActor(ActorHub hub, Object[] reads, Object[] takes) {
        super(hub, 60_000);
        this.reads = reads;
        this.takes = takes;
        register();
    }

    @Override
    public Object[] getReadTemplates() {
        return reads;
    }

    @Override
    public Object[] getTakeTemplates() {
        return takes;
    }

    @Override
    public void receive(ActorMessage msg) {
        received.add(new Received(((FieldHolder) msg.getPayload()).getFieldA(), msg.getOriginatorId()));
    }

    /// In no particular order. A list, in order to reveal duplicates.
    public List<Received> received() {
        return received;
    }

    public record Received(String value, Long originatorId) {
    }
}
