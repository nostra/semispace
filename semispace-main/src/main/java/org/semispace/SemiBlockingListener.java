/*
 * ============================================================================
 *
 *  File:     SemiBlockingListener.java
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
 *  Created:      30. des.. 2007
 * ============================================================================
 */

package org.semispace;

import org.jspecify.annotations.Nullable;
import org.semispace.event.SemiAvailabilityEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Block until notification or timeout.
 */
public class SemiBlockingListener implements SemiEventListener<SemiAvailabilityEvent> {
    private static final Logger log = LoggerFactory.getLogger(SemiBlockingListener.class);
    private transient volatile @Nullable CountDownLatch latch;
    private transient volatile Boolean beenNotified;

    public SemiBlockingListener() {
        reset();
    }

    /**
     * Resetting notified state - necessary for re-blocking
     */
    public final void reset() {
        this.beenNotified = Boolean.FALSE;
    }

    @Override
    public void notify(SemiAvailabilityEvent theEvent) {
        //log.debug("Notify");
        this.beenNotified = Boolean.TRUE;
        unblock();
    }

    private void unblock() {
        if (latch != null) {
            //log.debug("Un-block");
            latch.countDown();
        }
    }

    /**
     * If re-blocking, call reset method first
     *
     * @param timeoutMs Maximum wait in milliseconds
     * @see #reset()
     */
    public void block(long timeoutMs) {
        latch = new CountDownLatch(1);
        try {
            if (!beenNotified.booleanValue()) {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException ignore) {
            log.error("Got interrupted exception (which unblocks await)");
            Thread.currentThread().interrupt();
        }
    }

    public boolean hasBeenNotified() {
        return beenNotified.booleanValue();
    }
}
