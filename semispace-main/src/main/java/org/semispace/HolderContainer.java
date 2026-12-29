/*
 * ============================================================================
 *
 *  File:     HolderContainer.java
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
 *  Created:      Apr 27, 2008
 * ============================================================================
 */

package org.semispace;

import org.semispace.exception.SemiSpaceObjectException;
import org.semispace.exception.SemiSpaceUsageException;
import org.semispace.spi.SerializedObject;
import org.semispace.spi.StorageEvent;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

/**
 * Container for holder elements.
 */
public class HolderContainer {
    private final AtomicLong idseq = new AtomicLong();
    private final List<Consumer<StorageEvent>> subscribers = new CopyOnWriteArrayList<>();
    private Map<String, HolderElement> heads = null;
    /**
     * Read / write lock
     */
    private final ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();

    HolderContainer() {
        heads = new ConcurrentHashMap<>();
    }

    /**
     * @param subscriber Receives what happens to all elements, in the thread which causes it
     */
    void subscribe(Consumer<StorageEvent> subscriber) {
        subscribers.add(subscriber);
    }

    private void publish(StorageEvent.Kind kind, Holder holder) {
        StorageEvent event = new StorageEvent(kind, holder.getId(), holder.getClassName(), holder.getSearchMap(),
                Instant.ofEpochMilli(holder.getLiveUntil()));
        subscribers.forEach(subscriber -> subscriber.accept(event));
    }

    public HolderElement next(String className) {
        rwl.writeLock().lock();
        try {
            return heads.get(className);
        } finally {
            rwl.writeLock().unlock();
        }
    }

    /**
     * Remove an element, and tell the subscribers why.
     *
     * @return false if the element did not exist
     */
    boolean remove(long id, String className, StorageEvent.Kind reason) {
        Holder removed = removeHolderById(id, className);
        if (removed == null) {
            return false;
        }
        publish(reason, removed);
        return true;
    }

    /**
     * @return false if the element did not exist
     */
    boolean renew(long id, String className, long liveUntil) {
        Holder holder = findById(id, className);
        if (holder == null) {
            return false;
        }
        holder.setLiveUntil(liveUntil);
        publish(StorageEvent.Kind.RENEWED, holder);
        return true;
    }

    /**
     * Subscribers are not told.
     */
    public Holder removeHolderById(long id, String className) {
        Holder toReturn = null;
        rwl.writeLock().lock();
        try {
            HolderElement head = heads.get(className);
            if (head == null) {
                return null;
            }
            toReturn = head.removeHolderById(id);
            if ((idseq.longValue() % 5000) == 0 && head.size() < 1) {
                // It may not be deterministic when this actually occurs, but that does not matter. 
                removeEmptyHeads();
            }

        } finally {
            rwl.writeLock().unlock();
        }
        return toReturn;
    }

    /**
     * Instance need to have been locked in beforehand.
     * Intended to be used occasionally in order to remove empty heads.
     */
    private void removeEmptyHeads() {
        List<String> toPurge = new ArrayList<String>();
        for (Map.Entry<String, HolderElement> entry : heads.entrySet()) {
            HolderElement head = entry.getValue();
            if (!head.isWaiting() && head.size() < 1) {
                toPurge.add(entry.getKey());
            }
        }
        for (String name : toPurge) {
            heads.remove(name);
        }
    }

    public Holder findById(long id, String className) {
        rwl.readLock().lock();

        try {
            HolderElement n = heads.get(className);
            if (n == null) {
                return null;
            }
            return n.findById(id);
        } finally {
            rwl.readLock().unlock();
        }
    }

    /**
     * Protected for the benefit of junit tests. Subscribers are not told.
     */
    protected void addHolder(Holder add) {
        rwl.writeLock().lock();
        try {
            if (add == null) {
                throw new SemiSpaceUsageException("Illegal to add null");
            }
            if (add.getClassName() == null) {
                throw new SemiSpaceObjectException("Need classname in holder with contents " + add.getContent());
            }
            HolderElement head = heads.get(add.getClassName());
            if (head == null) {
                head = HolderElement.createNewCollection(add);
                heads.put(add.getClassName(), head);
            } else {
                head.addHolder(add);
            }
        } finally {
            rwl.writeLock().unlock();
        }
    }

    /**
     * Method presumed called on first object, which is the holder object. Returning count, excluding holder.
     */
    public int size() {
        rwl.readLock().lock();
        try {
            if (heads == null) {
                return 0;
            }
            int size = 0;

            for (HolderElement head : heads.values()) {
                size += head.size();
            }
            return size;
        } finally {
            rwl.readLock().unlock();
        }

    }

    public Holder readHolderWithId(long id) {
        return heads.values().stream()
                .map(head -> head.findById(id))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    /**
     * @param time Elements which lived until before this time are expired
     */
    List<Holder> findExpired(long time) {
        return heads.values().stream()
                .flatMap(head -> Arrays.stream(head.toArray()))
                .filter(holder -> holder.getLiveUntil() < time)
                .toList();
    }

    /**
     * Return all ids present. Notice that this method will
     * be rather network expensive, and is only intended to
     * be used for persistence purposes.
     */
    public Long[] findAllHolderIds() {
        return heads.values().stream()
                .flatMap(head -> Arrays.stream(head.toArray()))
                .map(Holder::getId)
                .toArray(Long[]::new);
    }

    public Holder addHolder(SerializedObject content, long liveUntil, String entryClassName, Map<String, String> searchMap) {
        // Methods used herein are thread safe, and therefore no reason to lock at this point.
        long holderId = incrementReturnNextId();
        Holder holder = new Holder(content, liveUntil, entryClassName, holderId, searchMap);
        addHolder(holder);
        publish(StorageEvent.Kind.AVAILABLE, holder);
        return holder;
    }

    public long incrementReturnNextId() {
        return idseq.incrementAndGet();
    }

    /**
     * @return Id of the element most recently added for the class. Dirty read is intentional
     */
    long lastAddedId(String className) {
        HolderElement e = heads.get(className);
        return e == null ? HolderElement.NOTHING_ADDED : e.getLastAddedId();
    }

    /**
     * Wait for an element to be added. Returns immediately if one was added after seenId was obtained.
     */
    void waitHolder(String className, long seenId, long timeoutMs) {
        HolderElement e = null;
        rwl.writeLock().lock();
        try {
            e = heads.get(className);
            if (e == null) {
                e = new HolderElement();
                heads.put(className, e);
            }
            e.registerWaiter();
        } finally {
            rwl.writeLock().unlock();
        }
        e.waitHolder(seenId, timeoutMs);
    }

    @Override
    public String toString() {
        return "HolderContainer{holders=" + size() + ", classBuckets=" + heads.size() + '}';
    }
}
