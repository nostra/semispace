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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.semispace.event.SemiAvailabilityEvent;

public class SemiBlockingListenerTest {

    @Test
    public void testBlockWaitsForGivenNumberOfMilliseconds() {
        SemiBlockingListener listener = new SemiBlockingListener();
        long elapsedMs = blockFor(listener, 200);

        assertFalse(listener.hasBeenNotified());
        assertTrue(elapsedMs >= 190, "Only waited " + elapsedMs + " ms");
    }

    @Test
    public void testNotificationEndsBlock() throws InterruptedException {
        SemiBlockingListener listener = new SemiBlockingListener();
        Thread notifier = new Thread(() -> {
            sleep(100);
            listener.notify(new SemiAvailabilityEvent(1));
        });
        notifier.start();
        long elapsedMs = blockFor(listener, 10_000);
        notifier.join();

        assertTrue(listener.hasBeenNotified());
        assertTrue(elapsedMs < 5000, "Waited " + elapsedMs + " ms");
    }

    @Test
    public void testBlockReturnsAtOnceWhenAlreadyNotified() {
        SemiBlockingListener listener = new SemiBlockingListener();
        listener.notify(new SemiAvailabilityEvent(1));

        assertTrue(blockFor(listener, 10_000) < 5000);
    }

    private static long blockFor(SemiBlockingListener listener, long ms) {
        long start = System.nanoTime();
        listener.block(ms);
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }
}
