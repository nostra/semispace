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

import org.semispace.spi.StorageEvent;

import static org.semispace.spi.StorageEvent.Kind.AVAILABLE;

/// A read or take which waits for a matching element to become available.
final class Waiter {

    private final String group;

    private final Map<String, String> template;

    private final Semaphore arrivals = new Semaphore(0);

    Waiter(String group, Map<String, String> template) {
        this.group = group;
        this.template = template;
    }

    void receive(StorageEvent event) {
        if (event.kind() == AVAILABLE && event.group().equals(group) && matches(event.searchMap())) {
            arrivals.release();
        }
    }

    private boolean matches(Map<String, String> searchMap) {
        return searchMap.entrySet().containsAll(template.entrySet());
    }

    /// Returns when a matching element has arrived since the last time, or when the time is up. The element may have been
    /// taken by others.
    void await(long timeoutMs) throws InterruptedException {
        if (arrivals.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS)) {
            // One search is sufficient for all which have arrived
            arrivals.drainPermits();
        }
    }
}
