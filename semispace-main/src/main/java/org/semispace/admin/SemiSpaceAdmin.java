/*
 * ============================================================================
 *
 *  File:     SemiSpaceAdmin.java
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
 *  Created:      16. feb.. 2008
 * ============================================================================
 */

package org.semispace.admin;

import org.jspecify.annotations.Nullable;
import org.semispace.SemiSpaceInterface;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class SemiSpaceAdmin implements SemiSpaceAdminInterface {
    private static final Logger log = LoggerFactory.getLogger(SemiSpaceAdmin.class);

    private final Clock clock;

    private SemiSpaceInterface space;

    private boolean beenInitialized;

    private ExecutorService pool;

    private @Nullable Thread shutDownHook;

    private PeriodicHarvest periodicHarvest;

    public SemiSpaceAdmin(SemiSpaceInterface terraSpace) {
        this(terraSpace, Clock.systemUTC());
    }

    /**
     * @param clock Decides when listeners expire. Elements expire according to the storage. TODO It is not used for measuring how long to wait.
     */
    public SemiSpaceAdmin(SemiSpaceInterface terraSpace, Clock clock) {
        this.clock = Objects.requireNonNull(clock, "Clock cannot be null");
        //*
        ThreadPoolExecutor tpe = new ThreadPoolExecutor(0, 5000,
                5L, TimeUnit.SECONDS,
                new SynchronousQueue<>(true));
        tpe.setThreadFactory(new DaemonDelegateFactory(tpe.getThreadFactory()));
        // Exchanging strategy. When thread pool is full, try to run on local thread.
        tpe.setRejectedExecutionHandler(new SemiSpaceRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy()));
        tpe.allowCoreThreadTimeOut(true);
        this.pool = tpe;
        /*/
        this.pool = Executors.newVirtualThreadPerTaskExecutor();
        // */
        this.space = terraSpace;
        this.beenInitialized = false;
        this.periodicHarvest = new PeriodicHarvest(this);
    }

    /**
     * @return space configured for this admin. Beneficiary for subclasses.
     */
    protected SemiSpaceInterface getSpace() {
        return space;
    }

    @Override
    public ExecutorService getThreadPool() {
        return pool;
    }

    @Override
    public boolean hasBeenInitialized() {
        return this.beenInitialized;
    }

    @Override
    public long calculateTime() {
        return clock.millis();
    }

    @Override
    public void performInitialization() {
        if (beenInitialized) {
            log.warn("Initialization called more than once.");
            return;
        }
        beenInitialized = true;

        Runnable hook = new Runnable() {
            @Override
            @SuppressWarnings("synthetic-access")
            public void run() {
                log.info("Shutdown hook shutting down semispace.");
                shutdownAndAwaitTermination();
            }
        };
        shutDownHook = new Thread(hook);
        Runtime.getRuntime().addShutdownHook(shutDownHook);

        periodicHarvest = new PeriodicHarvest(this);
        periodicHarvest.startReaper();
    }

    /**
     * The cached thread pool has a timeout of a minute, so a shutdown is not immediate. This method will try to speed
     * up the process, but it is not mandatory to use it.
     * The method is protected for the benefit of subclasses.
     */
    protected void shutdownAndAwaitTermination() {
        if (pool.isShutdown() && periodicHarvest.isCancelled()) {
            // Already had a shutdown notification.
            return;
        }
        periodicHarvest.cancelReaper();
        pool.shutdown(); // Disable new tasks from being submitted
        try {
            // Wait a while for existing tasks to terminate
            if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
                pool.shutdownNow(); // Cancel currently executing tasks
                // Wait a while for tasks to respond to being cancelled
                if (!pool.awaitTermination(60, TimeUnit.SECONDS)) {
                    log.warn("Pool did not terminate");
                }
            }
        } catch (InterruptedException ignored) {
            // (Re-)Cancel if current thread also interrupted
            pool.shutdownNow();
            // Preserve interrupt status
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Remove shutdown hook which otherwise is run when the space is shut down.
     * Primarily used when exchanging this admin with another.
     */
    public void removeShutDownHook() {
        periodicHarvest.cancelReaper();
        if (shutDownHook != null) {
            Runtime.getRuntime().removeShutdownHook(shutDownHook);
        }
    }
}
