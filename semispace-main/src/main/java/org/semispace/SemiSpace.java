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

import org.semispace.admin.InternalQuery;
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
import org.semispace.spi.SemiSpaceSerializer;
import org.semispace.spi.SerializedObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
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
    private static final String ADMIN_GROUP_IS_FLAGGED = "adminGroupIsFlagged";
    private static final Logger log = LoggerFactory.getLogger(SemiSpace.class);
    /**
     * Thread safe cache, which does not prevent classes from being unloaded.
     */
    private static final ClassValue<Field[]> PUBLIC_FIELDS = new ClassValue<>() {
        @Override
        protected Field[] computeValue(Class<?> type) {
            return type.getFields();
        }
    };
    private static SemiSpace instance = null;
    private final AtomicLong listenerId = new AtomicLong();
    private final SemiSpaceStatistics statistics;
    private final HolderContainer elements;
    private transient Map<Long, ListenerHolder> listeners;
    private transient SemiSpaceAdminInterface admin;
    private transient SemiSpaceSerializer serializer;


    private SemiSpace(SemiSpaceSerializer serializer) {
        this(serializer, null, new HolderContainer());
        setAdmin(new SemiSpaceAdmin(this, this.serializer));
    }

    /**
     * For the benefit of tests, which need spaces that are separate from the regular one.
     *
     * @param admin    Must have been initialized
     * @param elements Spaces with the same elements act as one distributed space. TODO Listeners are only notified of
     *                 what is written in their own space.
     */
    SemiSpace(SemiSpaceSerializer serializer, SemiSpaceAdminInterface admin, HolderContainer elements) {
        this.elements = elements;
        listeners = new ConcurrentHashMap<>();
        statistics = new SemiSpaceStatistics();
        this.serializer = serializer;
        this.admin = admin;
    }

    private static SemiSpaceSerializer findSerializer() {
        List<ServiceLoader.Provider<SemiSpaceSerializer>> providers = ServiceLoader.load(SemiSpaceSerializer.class).stream().toList();
        if (providers.isEmpty()) {
            throw new SemiSpaceUsageException("No serializer found. Add a dependency which has one, such as " +
                    "semispace-serializer-jackson, or supply it to retrieveSpace.");
        }
        if (providers.size() > 1) {
            throw new SemiSpaceUsageException("Found several serializers. Supply the one to use to retrieveSpace. Found: " +
                    providers.stream().map(provider -> provider.type().getName()).toList());
        }
        return providers.getFirst().get();
    }

    /**
     * The first call creates the space, with the serializer found among the dependencies of the application.
     *
     * @return Return the space
     */
    public static synchronized SemiSpaceInterface retrieveSpace() {
        return retrieveOrCreate(SemiSpace::findSerializer);
    }

    /**
     * @param serializer Only used by the first call, which creates the space
     * @return Return the space
     */
    public static synchronized SemiSpaceInterface retrieveSpace(SemiSpaceSerializer serializer) {
        return retrieveOrCreate(() -> serializer);
    }

    private static SemiSpaceInterface retrieveOrCreate(Supplier<SemiSpaceSerializer> serializer) {
        if (instance == null) {
            instance = new SemiSpace(serializer.get());
        }
        if (!instance.admin.hasBeenInitialized()) {
            instance.admin.performInitialization();
        }
        return instance;
    }

    /**
     *
     * @see org.semispace.SemiSpaceInterface#notify(Object, SemiEventListener, long)
     */
    @Override
    public SemiEventRegistration notify(Object tmpl, SemiEventListener listener, long durationMs) {
        Objects.requireNonNull(tmpl, "Template cannot be null");
        Objects.requireNonNull(listener, "Listener cannot be null");
        Map<String, String> searchProps = retrievePropertiesFromObject(tmpl);
        return notify(searchProps, listener, durationMs);
    }

    /**
     * Basically the same as the notify method demanded by the interface, except that it accepts search properties
     * directly. Used from the web services class. None of the parameters can be null
     *
     * @return a registration object
     * @throws org.semispace.exception.SemiSpaceException if trouble
     */
    public SemiEventRegistration notify(Map<String, String> searchProps, SemiEventListener<SemiEvent> listener, long durationMs) {
        Objects.requireNonNull(listener, "Listener cannot be null");
        Objects.requireNonNull(searchProps, "Search properties cannot be null");

        if (durationMs <= 0) {
            throw new SemiSpaceUsageException("Duration must be greater than 0. It was " + durationMs);
        }

        ListenerHolder holder = new ListenerHolder(listenerId.incrementAndGet(), listener, timeAfter(durationMs),
                searchProps);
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

            } else if (hasSubSet(distributedEvent.getEntrySet(), listener.getSearchMap())) {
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
        return write.getLease();
    }

    private SemiLease writeInternally(Object entry, long durationMs) {
        Objects.requireNonNull(entry, "Entry cannot be null");
        String entryClassName = entry.getClass().getName();
        if (entry instanceof InternalQuery) {
            entryClassName = InternalQuery.class.getName();
        }
        SerializedObject content = serializer.serialize(entry);
        Map<String, String> searchMap = retrievePropertiesFromObject(entry);
        return writeToElements(entryClassName, durationMs, content, searchMap);
    }

    /**
     * This method is public for the benefit of the web services, which shortcuts the writing process.
     * All values are expected to be non-null and valid upon entry.
     */
    public SemiLease writeToElements(String entryClassName, long durationMs, SerializedObject content, Map<String, String> searchMap) {
        // Need to add holder within lock. This indicates that HolderContainer has some thread safety issues
        Holder holder = elements.addHolder(content, timeAfter(durationMs), entryClassName, searchMap);

        SemiLease lease = new ElementLease(holder, this);
        statistics.increaseWrite();

        SemiAvailabilityEvent semiEvent = new SemiAvailabilityEvent(holder.getId());

        distributeEvent(new DistributedEvent(holder.getClassName(), semiEvent,
                holder.getSearchMap()));

        return lease;
    }

    private void distributeEvent(final DistributedEvent distributedEvent) {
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
    public <T> T read(T tmpl, long timeoutMs) {
        Objects.requireNonNull(tmpl, "Template cannot be null");
        SerializedObject found = findOrWaitLeaseForTemplate(retrievePropertiesFromObject(tmpl), timeoutMs, false);
        return deserialize(found, tmpl);
    }

    /**
     * @param tmpl An element only matches a template of its own class, which therefore is the class of the result
     */
    @SuppressWarnings("unchecked")
    private <T> T deserialize(SerializedObject found, T tmpl) {
        return found == null ? null : serializer.deserialize(found, (Class<T>) tmpl.getClass());
    }

    /**
     * Public for the benefit of the webservices interface.
     *
     * @param timeoutMs        how long to wait in milliseconds. If zero or negative, query once.
     * @param isToTakeTheLease true if the element shall be marked as taken.
     * @return Serialized version of data, if found, or null
     */
    public SerializedObject findOrWaitLeaseForTemplate(Map<String, String> templateSet, long timeoutMs, boolean isToTakeTheLease) {
        // Not measured with the clock used for leases, as that may be adjusted while waiting
        final long start = System.nanoTime();
        String className = templateSet.get("class");
        if (templateSet.get(SemiSpace.ADMIN_GROUP_IS_FLAGGED) != null) {
            className = InternalQuery.class.getName();
        }
        SerializedObject found = null;
        do {
            final long remainingMs = timeoutMs - elapsedMsSince(start);
            if (isToTakeTheLease) {
                statistics.increaseBlockingTake();
            } else {
                statistics.increaseBlockingRead();
            }

            final long seenId = elements.lastAddedId(className);
            found = findLeaseForTemplate(templateSet, isToTakeTheLease);

            if (found == null && remainingMs > 0) {
                Thread.yield(); // Need to yield to avoid rare deadlock
                elements.waitHolder(className, seenId, remainingMs);
            }
            if (isToTakeTheLease) {
                statistics.decreaseBlockingTake();
            } else {
                statistics.decreaseBlockingRead();
            }

            // An interrupted thread cannot wait, and would otherwise search continuously until the timeout
        } while (found == null && elapsedMsSince(start) < timeoutMs && !Thread.currentThread().isInterrupted());
        return found;
    }

    /**
     * @param start Value obtained from System.nanoTime()
     */
    private static long elapsedMsSince(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    @Override
    public <T> T readIfExists(T tmpl) {
        Objects.requireNonNull(tmpl, "Template cannot be null");
        return read(tmpl, 0);
    }

    /**
     * @return Serialized version of found object
     */
    private SerializedObject findLeaseForTemplate(Map<String, String> templateSet, boolean isToTakeTheLease) {
        // Read all elements until element is found. Side effect is to generate eviction list.
        if (templateSet.get("class") == null) {
            throw new SemiSpaceObjectException("Did not expect classname to be null");
        }
        String className = templateSet.get("class");
        if (templateSet.get(SemiSpace.ADMIN_GROUP_IS_FLAGGED) != null) {
            className = InternalQuery.class.getName();
        }

        HolderElement next = elements.next(className);
        Holder found = null;
        List<Holder> toEvict = new ArrayList<>();
        if (next != null) {
            Iterator<Holder> it = next.iterator();
            while (found == null && it.hasNext()) {
                Holder elem = it.next();
                if (elem.getLiveUntil() < admin.calculateTime()) {
                    toEvict.add(elem);
                    elem = null;
                }
                if (elem != null && hasSubSet(elem.getSearchMap().entrySet(), templateSet)) {
                    found = elem;
                }
            }
        }

        for (Holder evict : toEvict) {
            if (!cancelElement(Long.valueOf(evict.getId()), false, evict.getClassName())) {
                log
                        .debug("Element with id "
                                + evict.getId()
                                + " should exist in most cases. This time, it is probably missing as it belongs to a timed out query.");
            }
        }
        boolean needToRetake = false;

        if (found != null) {
            if (isToTakeTheLease && !cancelElement(Long.valueOf(found.getId()), isToTakeTheLease, found.getClassName())) {
                log.info("Element with id " + found.getId() + " ceased to exist during take. "
                        + "This is not an error; Just an indication of a busy space. ");
                found = null;
                needToRetake = true;
            }
        }

        if (needToRetake) {
            // As element ceased to exist during take, I need to try again. The chances of this is rather slim.
            // Nevertheless, this is needed as the query might have zero in timeoutMs.
            return findLeaseForTemplate(templateSet, isToTakeTheLease);

        } else if (found != null) {
            if (isToTakeTheLease) {
                statistics.increaseTake();
            } else {
                statistics.increaseRead();
            }
        } else {
            if (isToTakeTheLease) {
                statistics.increaseMissedTake();
            } else {
                statistics.increaseMissedRead();
            }
        }
        if (found != null) {
            return found.getContent();
        }
        return null;
    }

    /**
     * Used for retrieving element with basis in id
     *
     * @return Element with given holder id, or null if not found (or expired
     */
    public Holder readHolderById(long hId) {
        Holder result = null;
        result = elements.readHolderWithId(hId);
        return result;
    }

    private boolean hasSubSet(Set<Entry<String, String>> containerEntrySet, Map<String, String> templateSubSet) {
        if (templateSubSet == null) {
            throw new SemiSpaceUsageException("Did not expect template sub set to be null");
        }
        Set<Entry<String, String>> templateEntrySet = templateSubSet.entrySet();
        return containerEntrySet.containsAll(templateEntrySet);
    }

    @Override
    public <T> T take(T tmpl, long timeoutMs) {
        Objects.requireNonNull(tmpl, "Template cannot be null");
        SerializedObject found = findOrWaitLeaseForTemplate(retrievePropertiesFromObject(tmpl), timeoutMs, true);
        return deserialize(found, tmpl);
    }

    @Override
    public <T> T takeIfExists(T tmpl) {
        Objects.requireNonNull(tmpl, "Template cannot be null");
        return take(tmpl, 0);
    }

    /**
     * Protected for the benefit of junit test(s)
     *
     * @param examine Non-null object
     */
    protected Map<String, String> retrievePropertiesFromObject(Object examine) {
        Map<String, String> map = fillMapWithPublicFields(examine);
        addGettersToMap(examine, map);
        // TODO : Delete (probably)
        /*
        if (!map.getOrDefault("class", "").startsWith("class ")) {
            // Workaround to make jackson serializer compatible with xstream same.
            map.put("class", "class "+examine.getClass().toString());
        }*/

        if (examine instanceof InternalQuery) {
            map.put(SemiSpace.ADMIN_GROUP_IS_FLAGGED, "true");
        }
        // Need to rename class entry in order to separate on class elements.
        String className = map.remove("class");
        map.put("class", className.substring("class ".length()));
        return map;
    }

    /**
     * Add an objects getter names and values in a map. Note that all values are converted to strings.
     */
    private void addGettersToMap(Object examine, Map<String, String> map) {
        final Set<String> getters = new HashSet<String>();
        final Method[] methods = examine.getClass().getMethods();
        final Map<String, Method> keyedMethod = new HashMap<String, Method>();
        final Map<String, String> keyedMethodName = new HashMap<String, String>();
        for (Method method : methods) {
            final String name = method.getName();
            if (method.getParameterCount() == 0 && name.startsWith("get") && name.length() > 3) {
                // Equalize key to [get][set][X]xx
                String normalized = name.substring(3, 4).toLowerCase() + name.substring(4);
                getters.add(normalized);
                keyedMethod.put(name, method);
                keyedMethodName.put(normalized, name);
                //log.info("Got name "+name+" which was normalized to "+normalized);
            }
        }
        for (String name : getters) {
            try {
                Object value = keyedMethod.get(keyedMethodName.get(name)).invoke(examine, null);
                //log.info(">> want to insert "+name+"="+value);
                if (value != null) {
                    map.put(name, "" + value);
                }
            } catch (IllegalAccessException e) {
                log.error("Could not access method g" + name + ". Got (masked exception) " + e.getMessage());
            } catch (InvocationTargetException e) {
                log.error("Could not access method g" + name + ". Got (masked exception) " + e.getMessage());
            }
        }
    }

    /**
     * Create a map and fill it with the public fields from the object, which
     * is the JavaSpace manner.
     */
    private Map<String, String> fillMapWithPublicFields(Object examine) {
        Field[] fields = PUBLIC_FIELDS.get(examine.getClass());
        Map<String, String> map = new HashMap<>();
        for (Field field : fields) {
            try {
                String name = field.getName();
                Object value = field.get(examine);

                if (value != null) {
                    map.put(name, "" + value);
                }
            } catch (IllegalAccessException e) {
                log.warn("Introspection gave exception - which is not re-thrown.", e);
            }
        }
        return map;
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
        List<Holder> expired = elements.findExpired(admin.calculateTime());
        if (!expired.isEmpty()) {
            log.debug("Evicting {} expired element(s). First ids: {}", expired.size(),
                    expired.stream().map(Holder::getId).sorted().limit(30).toList());
        }
        for (Holder evict : expired) {
            cancelElement(Long.valueOf(evict.getId()), false, evict.getClassName());
        }
    }

    /**
     * Return the number of elements in the space. Notice that this may report old elements that have not been purged
     * yet.
     */
    public int numberOfSpaceElements() {
        int size;
        size = elements.size();
        return size;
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

    /**
     * @param isTake true if reason for the cancellation is a take.
     */
    protected boolean cancelElement(Long id, boolean isTake, String className) {
        boolean success = false;

        Holder elem = elements.removeHolderById(id.longValue(), className);
        if (elem != null) {
            if (elem.getId() != id.longValue()) {
                throw new SemiSpaceInternalException("Sanity problem. Removed " + id.longValue() + " and got back element with id " + elem.getId());
            }
            success = true;
            SemiEvent semiEvent = null;
            if (isTake) {
                semiEvent = new SemiTakenEvent(elem.getId());
            } else {
                semiEvent = new SemiExpirationEvent(elem.getId());
            }
            distributeEvent(new DistributedEvent(elem.getClassName(), semiEvent,
                    elem.getSearchMap()));

        }

        return success;
    }

    /**
     * @return true if the object actually was renewed. (I.e. it exists and got a new lifetime.)
     */
    protected boolean renewElement(Holder holder, long durationMs) {
        boolean success = false;
        Holder elem = elements.findById(holder.getId(), holder.getClassName());
        if (elem != null) {
            elem.setLiveUntil(timeAfter(durationMs));
            success = true;
            distributeEvent(new DistributedEvent(elem.getClassName(), new SemiRenewalEvent(
                    elem.getId(), elem.getLiveUntil()), elem.getSearchMap()));
        }

        return success;
    }

    /**
     * @see HolderContainer#findAllHolderIds
     */
    public Long[] findAllHolderIds() {
        return elements.findAllHolderIds();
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

        private Exception exception;

        private SemiLease lease;

        protected WrappedInternalWriter(Object entry, long durationMs) {
            this.entry = entry;
            this.durationMs = durationMs;
        }

        public Exception getException() {
            return this.exception;
        }

        public SemiLease getLease() {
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
