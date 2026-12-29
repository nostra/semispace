/*
 * ============================================================================
 *
 *  File:     SemiEventListener.java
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
 *  Created:      23. des.. 2007
 * ============================================================================
 */

package org.semispace;

import org.semispace.event.SemiEvent;

/**
 * Is told what happens to elements which match the template given to
 * {@link SemiSpaceInterface#notify(Object, SemiEventListener, long)}, also when caused by other spaces with the same
 * storage. What to expect is the same for all storages:
 * <ul>
 * <li><b>Threads:</b> Events normally arrive in other threads than the one which caused them, and several may arrive at
 * the same time. A listener must be thread safe. It should also be quick, as listeners of the same event are notified
 * one after another, starting with the one which expires first.</li>
 * <li><b>Order:</b> There is none. The event that an element was taken may arrive before the event that it became
 * available.</li>
 * <li><b>Number of times:</b> An event arrives once, and never twice. It may be lost, such as when the connection to a
 * storage is broken. Do not rely on events alone when every element must be processed.</li>
 * <li><b>The element may be gone</b> when the event arrives, as others may have taken it. Use
 * {@link SemiSpaceInterface#takeIfExists(Object)}, and be prepared for null.</li>
 * <li><b>Expiration</b> is not told at the moment the lease ends, but when the space discovers it. The event is also
 * sent when a lease is cancelled.</li>
 * <li><b>Type of event:</b> A listener for a subclass of {@link SemiEvent} only gets events of that class.</li>
 * <li><b>Exceptions</b> do not affect other listeners. They are logged, except for ClassCastException, which cannot be
 * distinguished from an event of another type.</li>
 * </ul>
 */
public interface SemiEventListener<E extends SemiEvent> {
    /**
     * @param theEvent Event which is subclass of the abstract SemiEvent
     * @see org.semispace.event.SemiEvent
     * @see org.semispace.event.SemiAvailabilityEvent
     * @see org.semispace.event.SemiTakenEvent
     * @see org.semispace.event.SemiRenewalEvent
     * @see org.semispace.event.SemiExpirationEvent
     */
    public void notify(E theEvent);
}
