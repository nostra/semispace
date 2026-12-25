/*
 * ============================================================================
 *
 *  File:     ActorNotification.java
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
 *  Created:      Jul 21, 2008
 * ============================================================================
 */

package org.semispace.actor;

import org.semispace.SemiEventListener;
import org.semispace.SemiSpaceInterface;
import org.semispace.event.SemiAvailabilityEvent;
import org.semispace.event.SemiEvent;
import org.semispace.exception.ActorException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Listener of a semispace template. The actor will be notified
 * with actor message.
 */
public class ActorNotification implements SemiEventListener<SemiAvailabilityEvent> {
    private static final Logger log = LoggerFactory.getLogger(ActorNotification.class);

    private Actor actor;

    private SemiSpaceInterface space;

    private Object template;

    private ExecutorService pool = null;

    private boolean toTake;

    public ActorNotification(Actor actor, SemiSpaceInterface space, Object template, boolean toTake) {
        this.actor = actor;
        this.space = space;
        this.template = template;
        this.toTake = toTake;

        // Do not need pool if swing actor
        if (!actor.getClass().isAnnotationPresent(SwingActor.class)) {
            pool = new ThreadPoolExecutor(0, Integer.MAX_VALUE, 5L, TimeUnit.SECONDS,
                    new SynchronousQueue<>());
        }

    }

    @Override
    public void notify(SemiAvailabilityEvent theEvent) {
        final Runnable receive = new ActorMessageTaker(theEvent);
        if (pool == null) {
            invokeOnSwingEventThread(receive);
        } else {
            pool.submit(receive);
        }
    }

    /**
     * Dispatches to {@code java.awt.EventQueue.invokeLater(Runnable)} via reflection.
     * <p>
     * Reflection confines the {@code java.desktop} dependency to the code path that
     * actually needs it; {@code module-info.java} declares it with
     * {@code requires static java.desktop} accordingly.
     */
    private static void invokeOnSwingEventThread(Runnable task) {
        try {
            Method invokeLater = Class.forName("java.awt.EventQueue")
                    .getMethod("invokeLater", Runnable.class);
            invokeLater.invoke(null, task);
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            throw new ActorException("@SwingActor requires the java.desktop module, "
                    + "which is not present on the module/class path.", e);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new ActorException("Failed to dispatch actor message on the Swing event thread.", e);
        }
    }

    /*
     * public void shutdown() { pool.shutdown(); try { if (!pool.awaitTermination(10, TimeUnit.SECONDS)) {
     * pool.shutdownNow(); // Cancel currently executing tasks pool.awaitTermination(60, TimeUnit.SECONDS); } } catch
     * (InterruptedException ie) { pool.shutdownNow(); Thread.currentThread().interrupt(); } }
     */

    private class ActorMessageTaker implements Runnable {
        private final SemiEvent theEvent;

        public ActorMessageTaker(SemiEvent theEvent) {
            this.theEvent = theEvent;
        }

        /**
         * Nobody examines the outcome of this task, so failures must be logged here in order to be noticed.
         */
        @Override
        public void run() {
            try {
                deliver();
            } catch (Exception e) {
                log.error("Could not deliver message to actor " + actor.getClass().getName() + ". The message is lost if it was taken from the space.", e);
            }
        }

        private void deliver() {
            Object element = null;
            if (toTake) {
                element = space.takeIfExists(template);
            } else {
                // TODO This reads the first element matching the template, not necessarily the one that triggered the
                //  event. When several matching elements are present, an actor may receive the same element repeatedly
                //  and never see the others, e.g. A, A, C instead of A, B, C. Consider reading by theEvent.getId().
                //  Note that SemiSpace.readHolderById(..) does not check the class or the expiry of the element.
                element = space.readIfExists(template);
            }
            //log.debug("incoming event with " + (element == null ? "null" : element.getClass().getName()));

            // final long holderId = theEvent.getId();
            ActorMessage payload = null;
            if (element instanceof ActorMessage) {
                payload = (ActorMessage) element;
            } else if (element != null) {
                payload = new ActorMessage();
                payload.setPayload(element);
                // Trying to find the manifest
                ActorManifest manifest = new ActorManifest(theEvent.getId());
                //log.debug("Trying to take with manifest " + theEvent.getId());
                if (toTake) {
                    manifest = space.take(manifest, 1000);
                } else {
                    manifest = space.read(manifest, 1000);
                }
                if (manifest != null) {
                    payload.setOriginatorId(manifest.getOriginatorId());
                }
            } else {
                log.debug("Probably having competing listeners, and this listener was not quick enough to take the object.");
                return;
            }


            final ActorMessage msg = payload;
            if (msg.getOriginatorId() == null) {
                throw new ActorException("Originator was not found for message with address " + msg.getAddress() + " and payload " + msg.getPayload().getClass().getName());
            }
            //final long holderId = theEvent.getId();
            //log.debug("Holder id=" + holderId + " Notifying "+ actor.getActorId()+" ("+actor.getClass().getName() + ") of "+ msg.getPayload().getClass()+" with address "+msg.getAddress());
            try {
                actor.receive(msg);
            } catch (Exception e) {
                log.error("Got exception with template:\n" + template + "\n... and incoming actor message ...\n" + msg, e);
            }
        }
    }
}
