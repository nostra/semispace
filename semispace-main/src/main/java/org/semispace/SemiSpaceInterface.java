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

/**
 * Operations possible to perform on space, inspired by the JavaSpace interface.
 */
public interface SemiSpaceInterface {
    /**
     * Write object into tuple space, with a lifetime
     * given in ms.
     *
     * @param obj        Object to be written into the space
     * @param durationMs Lifetime in milliseconds of the written object
     * @return the resulting lease
     */
    SemiLease write(Object obj, long durationMs);

    /**
     * Read an object from the space, which has matching fields (or getters)
     * with the template
     *
     * @param template   Object of exactly the same type as what
     *                   is wanted as return value, with zero or more none-null fields or getters.
     * @param timeoutMs  How long you are willing to wait for an answer / match, in milliseconds. If zero or
     *                   negative, the space is searched once.
     * @return An object when matches the template, or null of none are found.
     */
    <T> T read(T template, long timeoutMs);

    /**
     * Same as read, with timeoutMs 0
     *
     * @see #read(Object, long)
     */
    <T> T readIfExists(T template);

    /**
     * Same as read, except that the object is removed from the space.
     *
     * @see #read(Object, long)
     */
    <T> T take(T template, long timeoutMs);

    /**
     * Same as take, with timeoutMs 0
     *
     * @see #take(Object, long)
     * @see #read(Object, long)
     */
    <T> T takeIfExists(T template);

    /**
     * Register a listener for a particular template search. See {@link SemiEventListener} for what it can expect.
     *
     * @param template   Template to be matched.
     * @param listener   Listener to be notified of what happens to elements which match the template
     * @param durationMs How long this particular listener is valid, in milliseconds.
     * @return An event registration
     */
    SemiEventRegistration notify(Object template,
                                        SemiEventListener<? extends SemiEvent> listener,
                                        long durationMs);

}
