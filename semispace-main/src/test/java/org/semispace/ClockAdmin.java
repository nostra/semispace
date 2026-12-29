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

import module java.base;

import org.semispace.admin.SemiSpaceAdminInterface;
import org.semispace.serializer.jackson.JacksonSerializer;
import org.semispace.spi.SpaceStorage;
import org.semispace.storage.memory.MemoryStorage;

/// Lets a test have a space of its own, where the test decides what the time is. Unlike the regular admin, it does not
/// look for other spaces, and is therefore ready at once. Nothing is harvested unless the test does so.
public final class ClockAdmin implements SemiSpaceAdminInterface {

    /// A space which shares neither elements nor listeners with other spaces.
    public static SemiSpace spaceWith(Clock clock) {
        return spaceWith(clock, new MemoryStorage(clock));
    }

    /// Spaces with the same storage act as one distributed space, where each has an admin of its own.
    static SemiSpace spaceWith(Clock clock, SpaceStorage storage) {
        return new SemiSpace(new JacksonSerializer(), new ClockAdmin(clock), storage);
    }

    private final Clock clock;

    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    private ClockAdmin(Clock clock) {
        this.clock = clock;
    }

    @Override
    public boolean hasBeenInitialized() {
        return true;
    }

    @Override
    public boolean isMaster() {
        return true;
    }

    @Override
    public long calculateTime() {
        return clock.millis();
    }

    @Override
    public void performInitialization() {
        // Nothing to initialize
    }

    @Override
    public ExecutorService getThreadPool() {
        return pool;
    }

    @Override
    public void notifyAboutEvent(DistributedEvent event) {
        // Nothing needs to be known about events
    }
}
