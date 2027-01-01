/*
 * ============================================================================
 *
 *  File:     SemiSpace.java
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

import org.jspecify.annotations.Nullable;
import org.semispace.admin.SemiSpaceAdmin;
import org.semispace.admin.SemiSpaceAdminInterface;
import org.semispace.event.SemiAvailabilityEvent;
import org.semispace.event.SemiEvent;
import org.semispace.event.SemiExpirationEvent;
import org.semispace.event.SemiRenewalEvent;
import org.semispace.event.SemiTakenEvent;
import org.semispace.exception.SemiSpaceInternalException;
import org.semispace.exception.SemiSpaceObjectException;
import org.semispace.exception.SemiSpaceUsageException;
import org.semispace.internal.SpaceKey;
import org.semispace.spi.SemiSpaceSerializer;
import org.semispace.spi.SerializedObject;
import org.semispace.spi.SpaceStorage;
import org.semispace.spi.StorageEvent;
import org.semispace.spi.StoredEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Serializable;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A tuple space implementation. This is
 * the main class from which the SemiSpace interface is obtained.
 */
public class SemiSpace implements SemiSpaceInterface {

    /**
     * One day in milliseconds
     */
    public static final long ONE_DAY = 86_400_000L;
    private static final Logger log = LoggerFactory.getLogger(SemiSpace.class);
    /**
     * How often a waiting read or take searches without being told to, in case an event was lost.
     */
    private static final long FALLBACK_SEARCH_MS = 2000;
    private static @Nullable SemiSpace instance = null;
    private final AtomicLong listenerId = new AtomicLong();
    private final SemiSpaceStatistics statistics;
    private final SpaceStorage storage;
    private final Set<Waiter> waiters = ConcurrentHashMap.newKeySet();
    private transient Map<Long, ListenerHolder> listeners;
    private transient SemiSpaceAdminInterface admin;
    private transient SemiSpaceSerializer serializer;


    private SemiSpace(SemiSpaceSerializer serializer, SpaceStorage storage) {
        this(serializer, SemiSpaceAdmin::new, storage);
    }

    /**
     * For the benefit of tests, which need spaces that are separate from the regular one.
     *
     * @param admin   Must have been initialized.
     * @param storage Spaces with the same storage act as one distributed space, where listeners are notified of what
     *                happens in all of them.
     */
    SemiSpace(SemiSpaceSerializer serializer, SemiSpaceAdminInterface admin, SpaceStorage storage) {
        this(serializer, _ -> admin, storage);
    }

    /**
     * @param adminOf Creates the admin of this space
     */
    private SemiSpace(SemiSpaceSerializer serializer, Function<SemiSpace, SemiSpaceAdminInterface> adminOf, SpaceStorage storage) {
        this.storage = Objects.requireNonNull(storage, "Storage cannot be null");
        listeners = new ConcurrentHashMap<>();
        statistics = new SemiSpaceStatistics();
        this.serializer = Objects.requireNonNull(serializer, "Serializer cannot be null");
        if (!storage.supports(serializer.mediaType())) {
            throw new SemiSpaceUsageException(storage.getClass().getSimpleName() + " does not support " + serializer.mediaType() +
                    ", which is what " + serializer.getClass().getSimpleName() + " creates.");
        }
        // Before subscribing, as an event may arrive at once
        this.admin = Objects.requireNonNull(adminOf.apply(this), "Admin cannot be null");
        storage.subscribe(this::receiveEvent);
    }

    private static SemiSpaceSerializer findSerializer() {
        return findService(SemiSpaceSerializer.class, ServiceLoader.load(SemiSpaceSerializer.class), "semispace-serializer-jackson");
    }

    private static SpaceStorage findStorage() {
        return findService(SpaceStorage.class, ServiceLoader.load(SpaceStorage.class), "semispace-storage-memory");
    }

    private static <T> T findService(Class<T> service, ServiceLoader<T> loader, String example) {
        List<ServiceLoader.Provider<T>> providers = loader.stream().toList();
        if (providers.isEmpty()) {
            throw new SemiSpaceUsageException("No " + service.getSimpleName() + " found. Add a dependency which has one, such as " +
                    example + ", or supply it to retrieveSpace.");
        }
        if (providers.size() > 1) {
            throw new SemiSpaceUsageException("Found several of " + service.getSimpleName() + ". Supply the one to use to retrieveSpace. Found: " +
                    providers.stream().map(provider -> provider.type().getName()).toList());
        }
        return providers.getFirst().get();
    }

    /**
     * The first call creates the space, with the serializer and the storage found among the dependencies of the
     * application.
     *
     * @return Return the space
     */
    public static synchronized SemiSpaceInterface retrieveSpace() {
        return retrieveOrCreate(() -> new SemiSpace(findSerializer(), findStorage()));
    }

    /**
     * The storage is found among the dependencies of the application.
     *
     * @param serializer Only used by the first call, which creates the space
     * @return Return the space
     */
    public static synchronized SemiSpaceInterface retrieveSpace(SemiSpaceSerializer serializer) {
        return retrieveOrCreate(() -> new SemiSpace(serializer, findStorage()));
    }

    /**
     * @param serializer Only used by the first call, which creates the space
     * @param storage    Only used by the first call. Decides when elements expire
     * @return Return the space
     */
    public static synchronized SemiSpaceInterface retrieveSpace(SemiSpaceSerializer serializer, SpaceStorage storage) {
        return retrieveOrCreate(() -> new SemiSpace(serializer, storage));
    }

    private static SemiSpaceInterface retrieveOrCreate(Supplier<SemiSpace> creator) {
        if (instance == null) {
            instance = creator.get();
        }
        if (!instance.admin.hasBeenInitialized()) {
            instance.admin.performInitialization();
        }
        return instance;
    }

    private static SemiEvent toSemiEvent(StorageEvent event) {
        return switch (event.kind()) {
            case AVAILABLE -> new SemiAvailabilityEvent(event.id());
            case TAKEN -> new SemiTakenEvent(event.id());
            case EXPIRED -> new SemiExpirationEvent(event.id());
            case RENEWED -> new SemiRenewalEvent(event.id(), event.liveUntil().toEpochMilli());
        };
    }

    /**
     * @param start Value obtained from System.nanoTime()
     */
    private static long elapsedMsSince(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    /**
     *
     * @see org.semispace.SemiSpaceInterface#notify(Object, SemiEventListener, long)
     */
    @Override
    public SemiEventRegistration notify(Object tmpl, SemiEventListener listener, long durationMs) {
        Objects.requireNonNull(tmpl, "Template cannot be null");
        Objects.requireNonNull(listener, "Listener cannot be null");

        if (durationMs <= 0) {
            throw new SemiSpaceUsageException("Duration must be greater than 0. It was " + durationMs);
        }

        ListenerHolder holder = new ListenerHolder(listenerId.incrementAndGet(), listener, timeAfter(durationMs),
                SpaceKey.of(tmpl));
        if (listeners.putIfAbsent(Long.valueOf(holder.getId()), holder) != null) {
            throw new SemiSpaceInternalException("Internal assertion error. Listener map already had element with id " + holder.getId());
        }
        statistics.increaseNumberOfListeners();
        SemiLease lease = new ListenerLease(holder, this);
        SemiEventRegistration eventRegistration = new SemiEventRegistration(holder.getId(), lease);
        return eventRegistration;
    }

    private long timeAfter(long durationMs) {
        long now = admin.calculateTime();
        return durationMs > Long.MAX_VALUE - now ? Long.MAX_VALUE : now + durationMs;
    }

    /**
     * Distributed notification method.
     */
    protected void notifyListeners(DistributedEvent distributedEvent) {
        final List<SemiEventListener> toNotify = new ArrayList<>();
        ListenerHolder[] listenerArray = listeners.values().toArray(new ListenerHolder[0]);
        Arrays.sort(listenerArray, new ShortestTtlComparator());
        for (ListenerHolder listener : listenerArray) {
            if (listener.getLiveUntil() < admin.calculateTime()) {

                cancelListener(listener);

            } else if (listener.matches(distributedEvent)) {
                SemiEventListener notifyMe = listener.getListener();
                toNotify.add(notifyMe);
            }
        }
        final SemiEvent event = distributedEvent.getEvent();
        for (SemiEventListener notify : toNotify) {
            try {
                notify.notify(event);
            } catch (ClassCastException _) {
                // Sadly enough, I need to ignore this due to type erasure.
            } catch (RuntimeException e) {
                log.error("Listener {} failed. Continuing with the other listeners.", notify.getClass().getName(), e);
            }
        }

        admin.notifyAboutEvent(distributedEvent);
    }

    /**
     * Notice that the lease time is the time in milliseconds the element is wants to live, <b>not</b> the system time
     * plus the time to live.
     *
     * @return The resulting lease
     */
    @Override
    public SemiLease write(final Object entry, final long durationMs) {
        Objects.requireNonNull(entry, "Entry cannot be null");

        WrappedInternalWriter write = new WrappedInternalWriter(entry, durationMs);

        Future<?> future = admin.getThreadPool().submit(write);
        Exception exception = null;
        try {
            future.get(10, TimeUnit.SECONDS);
        } catch (CancellationException | ExecutionException e) {
            log.error("Got exception", e);
            exception = e;
        } catch (InterruptedException e) {
            log.error("Got exception", e);
            exception = e;
            Thread.currentThread().interrupt();
        } catch (TimeoutException e) {
            log.error("Not expected to run into a timeout writing an entry", e);
            exception = e;
        }

        if (write.getException() != null || exception != null) {
            String error = "Writing object (of type " + entry.getClass().getName() + ") to space gave exception.";
            if (write.getException() != null) {
                exception = write.getException();
            }
            throw new SemiSpaceObjectException(error, exception);
        }
        return Objects.requireNonNull(write.getLease(), "lease");
    }

    private SemiLease writeInternally(Object entry, long durationMs) {
        Objects.requireNonNull(entry, "Entry cannot be null");
        SerializedObject content = serializer.serialize(entry);
        SpaceKey searchable = SpaceKey.of(entry);
        StoredEntry stored = storage.insert(searchable.group(), searchable.properties(), content, Duration.ofMillis(durationMs));
        statistics.increaseWrite();
        return new ElementLease(stored.id(), this);
    }

    /**
     * Called by the storage, also when the event was caused by another space.
     */
    private void receiveEvent(StorageEvent event) {
        waiters.forEach(waiter -> waiter.receive(event));
        distributeEvent(event);
    }

    private void distributeEvent(StorageEvent event) {
        final DistributedEvent distributedEvent = new DistributedEvent(event.group(), toSemiEvent(event), event.searchMap());
        final Runnable distRunnable = () -> notifyListeners(distributedEvent);
        if (!getAdmin().getThreadPool().isShutdown()) {
            try {
                admin.getThreadPool().execute(distRunnable);
            } catch (RejectedExecutionException e) {
                log.error("Could not schedule notification", e);
            }
        } else {
            log.warn("Thread pool is shut down, not relaying event");
        }
    }

    @Override
    public <T> @Nullable T read(T tmpl, long timeoutMs) {
        Objects.requireNonNull(tmpl, "Template cannot be null");
        SerializedObject found = findOrWaitLeaseForTemplate(SpaceKey.of(tmpl), timeoutMs, false);
        return deserialize(found, tmpl);
    }

    /**
     * @param tmpl An element only matches a template of its own class, which therefore is the class of the result
     */
    @SuppressWarnings("unchecked")
    private <T> @Nullable T deserialize(@Nullable SerializedObject found, T tmpl) {
        return found == null ? null : serializer.deserialize(found, (Class<T>) tmpl.getClass());
    }

    /**
     * @param timeoutMs        how long to wait in milliseconds. If zero or negative, query once.
     * @param isToTakeTheLease true if the element shall be marked as taken.
     * @return Serialized version of data, if found, or null
     */
    private @Nullable SerializedObject findOrWaitLeaseForTemplate(SpaceKey spaceKey, long timeoutMs, boolean isToTakeTheLease) {
        // Not measured with the clock used for leases, as that may be adjusted while waiting
        final long start = System.nanoTime();
        final Waiter waiter = new Waiter(spaceKey);
        // Before the first search, in order to not miss an element written just after it
        waiters.add(waiter);
        if (isToTakeTheLease) {
            statistics.increaseBlockingTake();
        } else {
            statistics.increaseBlockingRead();
        }
        try {
            SerializedObject found = findLeaseForTemplate(spaceKey, isToTakeTheLease);
            long remainingMs = timeoutMs;
            while (found == null && remainingMs > 0) {
                waiter.await(Math.min(remainingMs, FALLBACK_SEARCH_MS));
                found = findLeaseForTemplate(spaceKey, isToTakeTheLease);
                remainingMs = timeoutMs - elapsedMsSince(start);
            }
            return found;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            waiters.remove(waiter);
            if (isToTakeTheLease) {
                statistics.decreaseBlockingTake();
            } else {
                statistics.decreaseBlockingRead();
            }
        }
    }

    @Override
    public <T> @Nullable T readIfExists(T tmpl) {
        Objects.requireNonNull(tmpl, "Template cannot be null");
        return read(tmpl, 0);
    }

    /**
     * @return Serialized version of found object
     */
    private @Nullable SerializedObject findLeaseForTemplate(SpaceKey spaceKey, boolean isToTakeTheLease) {
        Optional<StoredEntry> found;
        if (isToTakeTheLease) {
            found = storage.take(spaceKey.group(), spaceKey.properties());
            found.ifPresentOrElse(_ -> statistics.increaseTake(), statistics::increaseMissedTake);
        } else {
            found = storage.find(spaceKey.group(), spaceKey.properties());
            found.ifPresentOrElse(_ -> statistics.increaseRead(), statistics::increaseMissedRead);
        }
        return found.map(StoredEntry::content).orElse(null);
    }

    /**
     * @param id As given by an event, or by {@link SemiLease#getHolderId()}
     * @return The element, unless it is gone or has expired
     */
    public Optional<StoredEntry> findById(long id) {
        return storage.findById(id);
    }

    @Override
    public <T> @Nullable T take(T tmpl, long timeoutMs) {
        Objects.requireNonNull(tmpl, "Template cannot be null");
        SerializedObject found = findOrWaitLeaseForTemplate(SpaceKey.of(tmpl), timeoutMs, true);
        return deserialize(found, tmpl);
    }

    @Override
    public <T> @Nullable T takeIfExists(T tmpl) {
        Objects.requireNonNull(tmpl, "Template cannot be null");
        return take(tmpl, 0);
    }

    /**
     * Return admin element
     */
    public SemiSpaceAdminInterface getAdmin() {
        return this.admin;
    }

    /**
     * Preparing for future injection of admin. Note that you
     * must call initialization <b>yourself</b> after setting the
     * object
     * <p>
     * This is tested in junit test (and under terracotta).
     * </p>
     */
    public void setAdmin(SemiSpaceAdminInterface admin) {
        this.admin = admin;
    }

    /**
     * Harvest old elements from diverse listeners. Used from
     * the periodic harvester and junit tests.
     */
    public void harvest() {

        for (ListenerHolder listener : listeners.values()) {
            if (listener.getLiveUntil() < admin.calculateTime()) {
                cancelListener(listener);

            }
        }
        int expired = storage.removeExpired();
        if (expired > 0) {
            log.debug("Removed {} expired element(s)", expired);
        }
    }

    /**
     * Return the number of elements in the space. Notice that this may report old elements that have not been purged
     * yet.
     */
    public int numberOfSpaceElements() {
        return Math.clamp(storage.size(), 0, Integer.MAX_VALUE);
    }

    /**
     * Need present statistics here due to spring JMX configuration.
     */
    public int numberOfBlockingRead() {
        return statistics.getBlockingRead();
    }

    /**
     * Need present statistics here due to spring JMX configuration.
     */
    public int numberOfBlockingTake() {
        return statistics.getBlockingTake();
    }

    /**
     * Need present statistics here due to spring JMX configuration.
     */
    public int numberOfMissedRead() {
        return statistics.getMissedRead();
    }

    /**
     * Need present statistics here due to spring JMX configuration.
     */
    public int numberOfMissedTake() {
        return statistics.getMissedTake();
    }

    /**
     * Need present statistics here due to spring JMX configuration.
     */
    public int numberOfNumberOfListeners() {
        return statistics.getNumberOfListeners();
    }

    /**
     * Need present statistics here due to spring JMX configuration.
     */
    public int numberOfRead() {
        return statistics.getRead();
    }

    /**
     * Need present statistics here due to spring JMX configuration.
     */
    public int numberOfTake() {
        return statistics.getTake();
    }

    /**
     * Need present statistics here due to spring JMX configuration.
     */
    public int numberOfWrite() {
        return statistics.getWrite();
    }

    /**
     * For the benefit of junit test(s) - defensively copied statistics
     */
    protected SemiSpaceStatistics getStatistics() {
        // Defensively copied statistics
        return statistics.copy();
    }

    /**
     * @return true if listener was removed
     */
    protected boolean cancelListener(ListenerHolder holder) {
        if (listeners.remove(Long.valueOf(holder.getId())) != null) {
            statistics.decreaseNumberOfListeners();
            return true;
        }

        return false;
    }

    protected boolean renewListener(ListenerHolder holder, long durationMs) {
        boolean success = false;

        ListenerHolder listener = listeners.get(Long.valueOf(holder.getId()));
        if (listener != null) {
            listener.setLiveUntil(timeAfter(durationMs));
            // Need to re-get due in order to be certain of liveness.
            success = listeners.get(Long.valueOf(holder.getId())) != null;
        }
        return success;
    }

    protected boolean cancelElement(long id) {
        return storage.cancel(id);
    }

    /**
     * @return true if the object actually was renewed. (I.e. it exists and got a new lifetime.)
     */
    protected boolean renewElement(long id, long durationMs) {
        return storage.renew(id, Duration.ofMillis(durationMs));
    }

    /**
     * Exposing serializer instance in order to allow outside manipulation of aliases and classloader affiliation.
     *
     * @return The serializer used.
     */
    public SemiSpaceSerializer getSerializer() {
        return serializer;
    }

    private static class ShortestTtlComparator implements Comparator<ListenerHolder>, Serializable {
        @Override
        public int compare(ListenerHolder o1, ListenerHolder o2) {
            if (o1 == null || o2 == null) {
                throw new SemiSpaceUsageException("Did not expect any null values for listenerHolder.");
            }
            return Long.compare(o1.getLiveUntil(), o2.getLiveUntil());
        }
    }

    /**
     * Need to wrap write in own thread in order to make terracotta pick it up.
     */
    protected class WrappedInternalWriter implements Runnable {
        private Object entry;

        private long durationMs;

        private @Nullable Exception exception;

        private @Nullable SemiLease lease;

        protected WrappedInternalWriter(Object entry, long durationMs) {
            this.entry = entry;
            this.durationMs = durationMs;
        }

        public @Nullable Exception getException() {
            return this.exception;
        }

        public @Nullable SemiLease getLease() {
            return lease;
        }

        @Override
        @SuppressWarnings("synthetic-access")
        public void run() {
            try {
                lease = writeInternally(entry, durationMs);
            } catch (Exception e) {
                log.debug("Got exception writing object.", e);
                exception = e;
            }
        }
    }
}
