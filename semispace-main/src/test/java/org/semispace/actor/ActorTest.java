/*
 * ============================================================================
 *
 *  File:     ActorTest.java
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
 *  Created:      Aug 4, 2008
 * ============================================================================
 */

package org.semispace.actor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.semispace.Await;
import org.semispace.SemiEventListener;
import org.semispace.SemiLease;
import org.semispace.SemiSpace;
import org.semispace.actor.example.Ping;
import org.semispace.actor.example.PingActor;
import org.semispace.actor.example.PongActor;
import org.semispace.event.SemiAvailabilityEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@TestInstance(Lifecycle.PER_CLASS)
public class ActorTest {
    private SemiSpace space;
    private ActorHub hub;
    private Logger log = LoggerFactory.getLogger(ActorTest.class);

    @BeforeAll
    public void setUp() {
        space = (SemiSpace) SemiSpace.retrieveSpace();
        hub = new ActorHub(space);
    }

    /**
     * This test was used to find a bug which was introduced when
     * the scope of a getter was mistakenly set to protected.
     */
    @Test
    public void testGiveAndTake() {
        ActorMessage template = new ActorMessage();
        template.setAddress(Long.valueOf(8));
        //template.setOriginatorId(Long.valueOf(111118));
        ActorMessage msg = new ActorMessage();
        msg.setAddress(Long.valueOf(7));

        assertNull(space.takeIfExists(msg));
        assertNull(space.takeIfExists(template));

        space.write(msg, 3600 * 24 * 1000);
        ActorMessage match = space.takeIfExists(template);

        assertNull(match, "The take template should not match any element in space. Template: " +
                space.getSerializer().serialize(template));
        assertNotNull(space.takeIfExists(msg));

    }

    @Test
    public void testSimpleActor() {
        int listenerNum = space.numberOfNumberOfListeners();
        PingActor pingActor = new PingActor(10, hub);
        PongActor pongActor = new PongActor(hub);
        assertEquals(listenerNum + 4, space.numberOfNumberOfListeners());
        pingActor.fireItUp();
        Await.until("actors to unregister", () -> space.numberOfNumberOfListeners() == listenerNum);

        assertEquals(10, pongActor.getPongCount());
    }

    @Test
    public void testManyCallsForActor() {
        int listenerNum = space.numberOfNumberOfListeners();
        PingActor pingActor = new PingActor(2000, hub);
        PongActor pongActor = new PongActor(hub);
        assertEquals(listenerNum + 4, space.numberOfNumberOfListeners());
        pingActor.fireItUp();
        Await.until("actors to unregister", () -> space.numberOfNumberOfListeners() == listenerNum);

        assertEquals(2000, pongActor.getPongCount());
    }

    @Test
    public void testListeningForPing() {
        NotificationTestListener listener = new NotificationTestListener();
        SemiLease listening = space.notify(new Ping(), listener, 1000).getLease();
        assertFalse(listener.notified);
        SemiLease ping = space.write(new Ping(), 1000);
        Await.until("notification", () -> listener.notified);
        // The other tests count listeners, and take any ping they find
        assertTrue(ping.cancel());
        assertTrue(listening.cancel());
    }

    protected class NotificationTestListener implements SemiEventListener<SemiAvailabilityEvent> {
        protected volatile boolean notified = false;

        public void notify(SemiAvailabilityEvent ignore) {
            notified = true;
        }
    }

}
