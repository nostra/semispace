/*
 * ============================================================================
 *
 *  File:     PeriodicHarvest.java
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
 *  Created:      Jul 11, 2008
 * ============================================================================
 */

package org.semispace.admin;

import org.jspecify.annotations.Nullable;
import org.semispace.SemiSpace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;

import static java.util.concurrent.TimeUnit.SECONDS;

/**
 * Harvest expired elements and listeners periodically. Spaces with the same storage all do this.
 */
public class PeriodicHarvest {
    private static final Logger log = LoggerFactory.getLogger(PeriodicHarvest.class);
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(1);
    private SemiSpaceAdmin semiSpaceAdmin;
    private @Nullable ScheduledFuture<?> handle;

    public PeriodicHarvest(SemiSpaceAdmin semiSpaceAdmin) {
        this.semiSpaceAdmin = semiSpaceAdmin;
        if (scheduler instanceof ScheduledThreadPoolExecutor) {
            ScheduledThreadPoolExecutor stpe = (ScheduledThreadPoolExecutor) scheduler;
            //stpe.setContinueExistingPeriodicTasksAfterShutdownPolicy(false);
            //stpe.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
            stpe.setThreadFactory(new DaemonDelegateFactory(stpe.getThreadFactory()));
        }
    }

    public void startReaper() {
        if (handle != null) {
            cancelReaper();
        }
        handle = scheduler.scheduleAtFixedRate(this::harvest, 60, 15, SECONDS);
    }

    /**
     * An exception would have prevented all later harvests.
     */
    void harvest() {
        try {
            if (semiSpaceAdmin.getSpace() instanceof SemiSpace space) {
                space.harvest();
            }
        } catch (RuntimeException e) {
            log.error("Harvest failed. Trying again later.", e);
        }
    }

    public void cancelReaper() {
        if (handle != null) {
            handle.cancel(true);
        }
        handle = null;
    }

    public boolean isCancelled() {
        if (handle != null) {
            return handle.isCancelled();
        }
        return true;
    }
}
