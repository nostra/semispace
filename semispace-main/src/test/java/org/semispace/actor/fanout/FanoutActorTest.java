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
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.semispace.SemiSpace;
import org.semispace.actor.ActorHub;

/// Fires alerts in rapid succession, and verifies that every subscriber gets each of them once.
public class FanoutActorTest {

    private static final List<String> KINDS = List.of("A", "B", "C");

    private static final int LISTENER_COUNT = 3;

    private static final long TIMEOUT_MS = 5_000;

    /// Time allowed for surplus deliveries to show up.
    private static final long SETTLE_MS = 200;

    @Test
    public void eachActorReceivesEachAlertExactlyOnce() throws InterruptedException {
        var hub = new ActorHub(SemiSpace.retrieveSpace());
        var subscriptions = new CountDownLatch(LISTENER_COUNT);
        var deliveries = new CountDownLatch(LISTENER_COUNT * KINDS.size());
        var sender = new FanoutTestSender(hub, subscriptions);
        var listeners = Stream.generate(() -> new FanoutTestListener(hub, deliveries))
            .limit(LISTENER_COUNT)
            .toList();

        try {
            sender.register();
            listeners.forEach(FanoutTestListener::register);
            listeners.forEach(FanoutTestListener::subscribe);
            assertCompletes(subscriptions, "subscriptions");

            KINDS.forEach(sender::fire);
            assertCompletes(deliveries, "deliveries");
            Thread.sleep(SETTLE_MS);

            assertAll(listeners.stream()
                .map(listener -> () -> assertEquals(KINDS, listener.receivedKinds())));
        } finally {
            listeners.forEach(FanoutTestListener::unregister);
            sender.unregister();

        }
    }

    private static void assertCompletes(CountDownLatch latch, String what) throws InterruptedException {
        assertTrue(latch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS),
            () -> "Missing " + latch.getCount() + " " + what);
    }
}
