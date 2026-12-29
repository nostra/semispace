/*
 * ============================================================================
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
 *  Created:      Feb 25, 2008
 * ============================================================================
 */
package org.semispace;

import org.semispace.event.SemiEvent;

import java.util.Map;

/**
 * Holds a reference to the listener, including how long it shall live.
 */
public class ListenerHolder {
    /**
     * When the lease ends, in milliseconds since 1970.
     * Volatile, because one thread changes it while others read it.
     */
    private volatile long liveUntil;
    private final long id;
    private final SemiEventListener<SemiEvent> listener;
    private final Map<String, String> searchMap;

    public ListenerHolder(long id, SemiEventListener<SemiEvent> listener, long liveUntil, Map<String, String> map) {
        this.listener = listener;
        this.liveUntil = liveUntil;
        this.searchMap = map;
        this.id = id;
    }

    public SemiEventListener<SemiEvent> getListener() {
        return this.listener;
    }

    public long getLiveUntil() {
        return this.liveUntil;
    }

    public Map<String, String> getSearchMap() {
        return this.searchMap;
    }

    public long getId() {
        return this.id;
    }

    protected void setLiveUntil(long liveUntil) {
        this.liveUntil = liveUntil;
    }

}
