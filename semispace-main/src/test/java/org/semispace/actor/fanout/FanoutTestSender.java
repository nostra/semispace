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

/// Publishes alerts to the actors that have asked for them with a [FanoutTestSubscribe] message.
public class FanoutTestSender extends Actor {

    /// Addresses of the subscribing actors.
    private final Set<Long> subscribers = ConcurrentHashMap.newKeySet();

    private final CountDownLatch subscriptions;

    public FanoutTestSender(ActorHub hub, CountDownLatch subscriptions) {
        super(hub);
        this.subscriptions = Objects.requireNonNull(subscriptions, "subscriptions");
    }

    public void fire(String kind) {
        subscribers.forEach(subscriber -> send(subscriber, new FanoutTestAlert(kind)));
    }

    @Override
    public Object[] getTakeTemplates() {
        return new Object[]{new FanoutTestSubscribe()};
    }

    @Override
    public void receive(ActorMessage msg) {
        if (!(msg.getPayload() instanceof FanoutTestSubscribe)) {
            throw new IllegalArgumentException("Expected a subscription, but got " + msg.getPayload());
        }
        subscribers.add(msg.getOriginatorId());
        subscriptions.countDown();
    }
}
