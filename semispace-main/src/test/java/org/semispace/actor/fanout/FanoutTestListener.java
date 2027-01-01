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
 *
 * Description:  See javadoc below
 */

package org.semispace.actor.fanout;

import module java.base;

import org.semispace.actor.Actor;
import org.semispace.actor.ActorHub;
import org.semispace.actor.ActorMessage;

/// Receives the alerts sent to its address. No templates are needed, as an actor always listens to its own address.
public class FanoutTestListener extends Actor {

    /// A list, and not a set, in order to reveal duplicates. Thread safe, as an actor may receive messages concurrently.
    private final List<FanoutTestAlert> received = new CopyOnWriteArrayList<>();

    private final CountDownLatch deliveries;

    public FanoutTestListener(ActorHub hub, CountDownLatch deliveries) {
        super(hub);
        this.deliveries = Objects.requireNonNull(deliveries, "deliveries");
    }

    /// The publisher must be registered in the space before this method is called.
    public void subscribe() {
        send(new FanoutTestSubscribe());
    }

    @Override
    public void receive(ActorMessage msg) {
        if (!(msg.getPayload() instanceof FanoutTestAlert alert)) {
            throw new IllegalArgumentException("Expected an alert, but got " + msg.getPayload());
        }
        received.add(alert);
        deliveries.countDown();
    }

    public List<String> receivedKinds() {
        return received.stream()
            .map(FanoutTestAlert::kind)
            .sorted()
            .toList();
    }
}
