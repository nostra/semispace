/*
 * ============================================================================
 *
 *  File:     SemiSpaceTest.java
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
 *  Created:      Mar 5, 2008
 * ============================================================================
 */

package org.semispace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestInstance.Lifecycle;
import org.semispace.admin.IdentifyAdminQuery;
import org.semispace.admin.SemiSpaceAdmin;
import org.semispace.admin.SemiSpaceAdminInterface;
import org.semispace.event.SemiAvailabilityEvent;
import org.semispace.event.SemiEvent;
import org.semispace.exception.SemiSpaceUsageException;
import org.semispace.serializer.jackson.JacksonSerializer;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@TestInstance(Lifecycle.PER_CLASS)
public class SemiSpaceTest {
    protected static class JunitIdListener implements SemiEventListener {
        private volatile long id;

        @Override
        public void notify(SemiEvent theEvent) {
            if (theEvent instanceof SemiAvailabilityEvent) {
                this.id = theEvent.getId();
            }
        }

        public long getId() {
            return this.id;
        }

    }

    private SemiSpace space;

    @BeforeAll
    protected void setUp() {
        // Need to cast, as some internal methods are tested.
        space = (SemiSpace) SemiSpace.retrieveSpace();
    }

    /**
     * Notice that this test is for the benefit of terracotta - it
     * does not have any meaning if not running within terracotta.
     * (Terracotta ran this test green in 2.5.2)
     */
    @Test
    public void testThatAdminCanBeSet() {
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");
        SemiLease lease = space.write(fh, 1000);
        SemiSpaceAdminInterface oldAdmin = space.getAdmin();
        var admin = new SemiSpaceAdmin(space, JacksonSerializer.jacksonSerializerFactory(false));
        admin.performInitialization();
        space.setAdmin(admin);
        assertTrue(lease.cancel());
        lease = space.write(fh, 1000);

        assertNotNull(space.takeIfExists(fh));
        assertFalse(lease.cancel());
        space.setAdmin(oldAdmin);
    }


    @Test
    public void testIssueWithMaxLong() {
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");
        space.write(fh, Long.MAX_VALUE);

        assertNotNull(space.takeIfExists(fh), "Lease time should not overflow.");
    }

    @Test
    public void testRetrievalOfHolderById() {
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");

        assertNull(space.readHolderById(-1));
        JunitIdListener jid = new JunitIdListener();
        SemiEventRegistration reg = space.notify(fh, jid, 5000);
        space.write(fh, 2500);
        Await.until("notification", () -> jid.getId() > 0);
        Holder read = space.readHolderById(jid.getId());
        assertNotNull(read);
        assertEquals(fh.getClass().getName(), read.getClassName());

        // Clean up
        space.takeIfExists(fh);
        assertTrue(reg.getLease().cancel(), "Failed to cancel notify lease");
    }

    @Test
    public void testRetrievePropertiesFromObject() {
        AlternateHolder holder = new AlternateHolder();
        holder.fieldA = "x";
        holder.fieldB = "y";
        Map<String, String> props = space.retrievePropertiesFromObject(holder);
        assertEquals(3, props.size());
        assertNotNull(props.get("class"));
        assertEquals(holder.getClass().getName(), props.get("class"));
    }

    @Test
    public void testRetrieveAdminPropertiesFromObject() {
        IdentifyAdminQuery iaq = new IdentifyAdminQuery();
        iaq.hasAnswered = Boolean.FALSE;
        Map<String, String> props = space.retrievePropertiesFromObject(iaq);
        assertEquals(3, props.size(), "Admin element has an extra (internal) entry");
        assertNotNull(props.get("class"));
        assertEquals(iaq.getClass().getName(), props.get("class"));
    }

    /**
     * All of these should give NPE
     */
    @Test
    public void testThatOperationsWithNull() {
        assertThrows(NullPointerException.class, () -> space.read(null, 100));
        assertThrows(NullPointerException.class, () -> space.readIfExists(null));
        assertThrows(NullPointerException.class, () -> space.take(null, 100));
        assertThrows(NullPointerException.class, () -> space.takeIfExists(null));
        assertThrows(NullPointerException.class, () -> space.notify(null, null, 100));
        assertThrows(SemiSpaceUsageException.class, () -> space.notify(new FieldHolder(), new JunitIdListener(), -1));
    }

    @Test
    public void testSimpleWrite() {
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");

        assertNull(space.readIfExists(new FieldHolder()));

        space.harvest();
        int before = space.numberOfSpaceElements();

        space.write(fh, 91000);
        space.write(fh, 91000);
        space.harvest();
        assertEquals(before + 2, space.numberOfSpaceElements());

        assertNotNull(space.takeIfExists(fh));
        assertEquals(before + 1, space.numberOfSpaceElements());
        assertNotNull(space.takeIfExists(fh), "I put two elements in space, and both should exist.");
        assertNull(space.readIfExists(fh));
    }

    @Test
    public void testSimpleWriteOf3Elements() {
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");

        space.harvest();
        int before = space.numberOfSpaceElements();

        space.write(fh, 91000);
        space.write(fh, 91000);
        space.write(fh, 91000);
        space.harvest();
        assertEquals(before + 3, space.numberOfSpaceElements());

        assertNotNull(space.takeIfExists(fh));
        assertNotNull(space.takeIfExists(fh));
        assertEquals(before + 1, space.numberOfSpaceElements());
        assertNotNull(space.takeIfExists(fh), "I put three elements in space, and all should exist.");
        assertNull(space.readIfExists(fh));
    }

    /**
     *
     */
    @Test
    public void testStatistics() {
        space.harvest();
        // I know the stats are defensively copied
        SemiSpaceStatistics before = space.getStatistics();
        int spaceSize = space.numberOfSpaceElements();
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");
        space.write(fh, 1000);
        assertEquals(spaceSize + 1, space.numberOfSpaceElements());
        assertNotNull(space.readIfExists(fh));
        assertNotNull(space.takeIfExists(fh));
        assertNull(space.readIfExists(fh));
        assertNull(space.takeIfExists(fh));

        SemiSpaceStatistics after = space.getStatistics();

        assertEquals(before.getRead() + 1, after.getRead());
        assertEquals(before.getMissedRead() + 1, after.getMissedRead());
        assertEquals(before.getTake() + 1, after.getTake());
        assertEquals(before.getMissedTake() + 1, after.getMissedTake());

        space.harvest();
        assertEquals(spaceSize, space.numberOfSpaceElements());
    }


    /**
     * Add notification size test when having a lease which can be canceled.
     */

    @Test
    public void testNotificationStatistics() {
        MutableClock clock = new MutableClock(Instant.EPOCH);
        SemiSpace space = ClockAdmin.spaceWith(clock);
        JunitEventListener listener = new JunitEventListener();
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");
        space.notify(fh, listener, 400);
        assertEquals(1, space.getStatistics().getNumberOfListeners());
        space.write(fh, 300);
        Await.until("notification", () -> listener.getCount() == 1);
        clock.advance(Duration.ofMillis(450));
        space.harvest();
        assertEquals(0, space.getStatistics().getNumberOfListeners());
    }

    /**
     * The purpose of this test is to figure out what happens when you
     * have a take in the notify. All elements should get notified, even
     * when it does not exist anymore.
     */
    @Test
    public void testTakeDuringNotify() {
        SemiSpace space = ClockAdmin.spaceWith(new MutableClock(Instant.EPOCH));
        SemiSpaceStatistics before = space.getStatistics();
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");
        JunitEventListener listener1 = new JunitEventListener();
        JunitTakingListener listener2 = new JunitTakingListener(space);
        JunitEventListener listener3 = new JunitEventListener();
        //JunitTakingListener listener4 = new JunitTakingListener();
        SemiEventRegistration reg1 = space.notify(fh, listener1, 400);
        SemiEventRegistration reg2 = space.notify(fh, listener2, 400);
        SemiEventRegistration reg3 = space.notify(fh, listener3, 400);
        space.write(fh, 100);

        // Test if increase in listener is deterministic
        SemiSpaceStatistics after = space.getStatistics();
        assertEquals(before.getNumberOfListeners() + 3, after.getNumberOfListeners());

        Await.until("notification of all listeners", () ->
                listener1.getCount() == 1 && listener2.getCount() == 1 && listener3.getCount() == 1);

        assertTrue(reg1.getLease().cancel());
        assertTrue(reg2.getLease().cancel());
        assertTrue(reg3.getLease().cancel());

        after = space.getStatistics();
        assertEquals(before.getNumberOfListeners(), after.getNumberOfListeners(), "Number of listeners should now be on same level");
        assertEquals(before.getTake() + 1, after.getTake());
        assertNull(space.takeIfExists(fh), "Element should have been taken by listener");
    }

    @Test
    public void testExtensionOfListener() {
        MutableClock clock = new MutableClock(Instant.EPOCH);
        SemiSpace space = ClockAdmin.spaceWith(clock);
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");
        JunitTakingListener listener = new JunitTakingListener(space);

        SemiEventRegistration reg = space.notify(fh, listener, 250);
        space.write(fh, 210);
        Await.until("first notification", () -> listener.getCount() == 1);
        clock.advance(Duration.ofMillis(90));

        assertTrue(reg.getLease().renew(250), "Should be allowed to renew lease");
        clock.advance(Duration.ofMillis(200));
        // Write element once more in order to be taken once more, now that the original lease has expired
        space.write(fh, 210);
        Await.until("second notification", () -> listener.getCount() == 2);
        assertTrue(reg.getLease().cancel());
    }

    @Test
    public void testLeaseCancel() {
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");

        SemiLease lease = space.write(fh, 99999);
        assertNotNull(space.readIfExists(fh));
        assertTrue(lease.cancel());
        assertNull(space.readIfExists(fh));
        assertFalse(lease.cancel());
    }

    @Test
    public void testLeaseRenew() {
        MutableClock clock = new MutableClock(Instant.EPOCH);
        SemiSpace space = ClockAdmin.spaceWith(clock);
        FieldHolder fh = new FieldHolder();
        fh.setFieldA("a");
        fh.setFieldB("b");

        SemiLease lease = space.write(fh, 200);
        clock.advance(Duration.ofMillis(100));
        assertTrue(lease.renew(500));
        clock.advance(Duration.ofMillis(120));
        assertNotNull(space.readIfExists(fh), "Element should still exist even if original lease has expired ");
        assertTrue(lease.cancel());
        assertNull(space.readIfExists(fh));
    }

    protected static class JunitEventListener implements SemiEventListener {
        private final AtomicInteger count = new AtomicInteger();

        @Override
        public void notify(SemiEvent theEvent) {
            if (theEvent instanceof SemiAvailabilityEvent) {
                count.incrementAndGet();
            }
        }

        public int getCount() {
            return count.get();
        }
    }

    /**
     * An element of the same type, which does not match, shall not make a blocking read or take spin.
     */
    @Test
    public void testBlockingQueryWaitsWhenOnlyOtherElementsArePresent() {
        SemiLease other = space.write(alternateHolder("other"), SemiSpace.ONE_DAY);
        try {
            SemiSpaceStatistics before = space.getStatistics();
            long start = System.nanoTime();
            assertNull(space.read(alternateHolder("absent"), 300));
            assertNull(space.take(alternateHolder("absent"), 300));
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            SemiSpaceStatistics after = space.getStatistics();

            assertTrue(elapsedMs >= 550, "Should have waited, but only used " + elapsedMs + " ms");
            int missedReads = after.getMissedRead() - before.getMissedRead();
            int missedTakes = after.getMissedTake() - before.getMissedTake();
            assertTrue(missedReads < 10, "Read did " + missedReads + " lookups");
            assertTrue(missedTakes < 10, "Take did " + missedTakes + " lookups");
        } finally {
            other.cancel();
        }
    }

    /**
     * Write at about the same time as the take starts to wait, in order to provoke a missed wakeup.
     */
    @Test
    public void testBlockingTakeDoesNotMissElementWrittenMeanwhile() throws Exception {
        SemiLease other = space.write(alternateHolder("other"), SemiSpace.ONE_DAY);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            for (int i = 0; i < 5000; i++) {
                String wanted = "wanted-" + i;
                Future<AlternateHolder> taken = executor.submit(() -> space.take(alternateHolder(wanted), 2000));
                space.write(alternateHolder(wanted), 10_000);
                assertNotNull(taken.get(), "Missed " + wanted);
            }
        } finally {
            executor.shutdownNow();
            other.cancel();
        }
    }

    /**
     * An interrupted thread shall give up, and not search over and over again until the timeout.
     */
    @Test
    public void testInterruptEndsBlockingRead() throws InterruptedException {
        int before = space.getStatistics().getMissedRead();
        AtomicBoolean stillInterrupted = new AtomicBoolean();
        Thread reader = new Thread(() -> {
            space.read(alternateHolder("absent"), 5000);
            stillInterrupted.set(Thread.currentThread().isInterrupted());
        });
        reader.start();
        Await.until("reader to wait", () -> reader.getState() == Thread.State.TIMED_WAITING);
        reader.interrupt();
        reader.join(2000);

        assertFalse(reader.isAlive(), "Read should have ended when interrupted.");
        assertTrue(stillInterrupted.get(), "Caller needs to be able to notice the interrupt.");
        int missedReads = space.getStatistics().getMissedRead() - before;
        assertTrue(missedReads < 10, "Read did " + missedReads + " lookups");
    }

    @Test
    public void testLongestPossibleLeaseDoesNotExpire() {
        SemiLease lease = space.write(alternateHolder("forever"), Long.MAX_VALUE);
        try {
            assertNotNull(space.readIfExists(alternateHolder("forever")));
            assertTrue(lease.renew(Long.MAX_VALUE));
            assertNotNull(space.readIfExists(alternateHolder("forever")));
        } finally {
            lease.cancel();
        }
    }

    @Test
    public void testLongestPossibleListenerIsNotified() throws InterruptedException {
        CountDownLatch notified = new CountDownLatch(2);
        SemiEventListener<SemiAvailabilityEvent> listener = event -> notified.countDown();
        SemiLease registered = space.notify(alternateHolder("event"), listener, Long.MAX_VALUE).getLease();
        SemiLease renewed = space.notify(alternateHolder("event"), listener, 5000).getLease();
        SemiLease element = null;
        try {
            assertTrue(renewed.renew(Long.MAX_VALUE));
            element = space.write(alternateHolder("event"), 5000);
            assertTrue(notified.await(2, TimeUnit.SECONDS));
        } finally {
            registered.cancel();
            renewed.cancel();
            if (element != null) {
                element.cancel();
            }
        }
    }

    @Test
    public void testLongestPossibleTimeoutKeepsWaiting() throws Exception {
        int missedBefore = space.numberOfMissedTake();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<AlternateHolder> taken = executor.submit(
                () -> space.take(alternateHolder("wanted"), Long.MAX_VALUE));
            Await.until("first search", () -> space.numberOfMissedTake() > missedBefore);
            int missedWhenWaiting = space.numberOfMissedTake();
            // Wakes the reader, which needs to continue to wait
            space.write(alternateHolder("other"), 5000).cancel();
            Await.until("search after wakeup", () -> space.numberOfMissedTake() > missedWhenWaiting);
            SemiLease lease = space.write(alternateHolder("wanted"), 5000);
            try {
                assertNotNull(taken.get(2, TimeUnit.SECONDS));
            } finally {
                lease.cancel();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void testFailingListenerDoesNotAffectOthers() throws InterruptedException {
        CountDownLatch notified = new CountDownLatch(1);
        SemiEventListener<SemiAvailabilityEvent> failing = event -> {
            var ise = new IllegalStateException("Intentional exception from test");
            ise.setStackTrace(new StackTraceElement[0]);
            throw ise;
        };
        SemiEventListener<SemiAvailabilityEvent> working = event -> notified.countDown();
        // Listeners with the shortest lifetime are notified first
        SemiLease first = space.notify(alternateHolder("event"), failing, 5000).getLease();
        SemiLease second = space.notify(alternateHolder("event"), working, 50_000).getLease();
        SemiLease element = space.write(alternateHolder("event"), 5000);
        try {
            assertTrue(notified.await(2, TimeUnit.SECONDS));
        } finally {
            first.cancel();
            second.cancel();
            element.cancel();
        }
    }

    @Test
    public void testOnlyRealGettersAreSearchable() {
        Map<String, String> properties = space.retrievePropertiesFromObject(new UnusualGetters());
        assertEquals("plain", properties.get("name"));
        assertFalse(properties.containsKey("label"), "Method needs a parameter, and is not a getter.");
    }

    public static class UnusualGetters {
        public String getName() {
            return "plain";
        }

        public String getLabel(int index) {
            return "label " + index;
        }

        public String get() {
            return "not a property";
        }
    }

    /**
     * How long to wait must not depend on the time used for leases, which may be adjusted or stand still.
     */
    @Test
    public void testReadTimesOutWhenTimeOfLeasesStandsStill() throws Exception {
        final long now = System.currentTimeMillis();
        SemiSpaceAdminInterface originalAdmin = space.getAdmin();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        space.setAdmin(new SemiSpaceAdmin(space, space.getSerializer()) {
            @Override
            public long calculateTime() {
                return now;
            }

            @Override
            public boolean hasBeenInitialized() {
                return true;
            }
        });
        try {
            Future<AlternateHolder> read = executor.submit(() -> space.read(alternateHolder("absent"), 100));
            assertNull(read.get(2, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
            space.setAdmin(originalAdmin);
        }
    }

    private static AlternateHolder alternateHolder(String fieldA) {
        AlternateHolder holder = new AlternateHolder();
        holder.fieldA = fieldA;
        return holder;
    }

    /**
     * Listener ids need to be unique, also when listeners are registered simultaneously.
     */
    @Test
    public void testConcurrentNotifyGivesUniqueIds() throws Exception {
        final int threads = 16;
        final int perThread = 2000;
        final int listenersBefore = space.getStatistics().getNumberOfListeners();
        final Map<String, String> searchProps = Map.of("class", "testConcurrentNotifyGivesUniqueIds");
        final SemiEventListener<SemiEvent> listener = event -> { };
        final CountDownLatch start = new CountDownLatch(1);
        final List<Future<List<SemiEventRegistration>>> futures = new ArrayList<>();
        final List<SemiEventRegistration> registrations = new ArrayList<>();

        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(executor.submit(() -> {
                    List<SemiEventRegistration> registered = new ArrayList<>();
                    start.await();
                    for (int j = 0; j < perThread; j++) {
                        registered.add(space.notify(searchProps, listener, SemiSpace.ONE_DAY));
                    }
                    return registered;
                }));
            }
            start.countDown();
            for (Future<List<SemiEventRegistration>> future : futures) {
                registrations.addAll(future.get());
            }
        } finally {
            executor.shutdownNow();
        }

        Set<Long> ids = new HashSet<>();
        for (SemiEventRegistration registration : registrations) {
            ids.add(registration.getId());
            assertTrue(registration.getLease().cancel(), "Listener should still be registered.");
        }
        assertEquals(threads * perThread, ids.size());
        assertEquals(listenersBefore, space.getStatistics().getNumberOfListeners());
    }

    protected static class JunitTakingListener implements SemiEventListener {
        private final AtomicInteger count = new AtomicInteger();
        private final SemiSpace space;

        public JunitTakingListener(SemiSpace space) {
            this.space = space;
        }

        @Override
        public void notify(SemiEvent theEvent) {
            FieldHolder fh = new FieldHolder();
            fh.setFieldA("a");
            fh.setFieldB("b");
            if (space.takeIfExists(fh) != null) {
                count.incrementAndGet();
            }
        }

        public int getCount() {
            return count.get();
        }
    }
}
