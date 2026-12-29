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

package org.semispace.storage.memory;

import module java.base;

import org.semispace.spi.SerializedObject;
import org.semispace.spi.SpaceStorage;
import org.semispace.spi.StorageEvent;
import org.semispace.spi.StorageEvent.Kind;
import org.semispace.spi.StoredEntry;

import static java.util.Objects.requireNonNull;
import static org.semispace.spi.StorageEvent.Kind.AVAILABLE;
import static org.semispace.spi.StorageEvent.Kind.EXPIRED;
import static org.semispace.spi.StorageEvent.Kind.RENEWED;
import static org.semispace.spi.StorageEvent.Kind.TAKEN;

/// Keeps the entries in memory. They are lost when the application stops. Spaces which are given the same instance share
/// the entries.
public final class MemoryStorage implements SpaceStorage {

    private static final Instant END_OF_TIME = Instant.ofEpochMilli(Long.MAX_VALUE);

    private final InstantSource clock;

    private final AtomicLong lastId = new AtomicLong();

    /// Entries by id, for each group. An empty group is kept, as there normally is one for each class.
    ///
    /// They are sorted, so that a search starts with the oldest entry. In a hash map it would have to pass the empty
    /// places of all entries which have been taken.
    private final Map<String, Map<Long, StoredEntry>> groups = new ConcurrentHashMap<>();

    private final List<Consumer<StorageEvent>> subscribers = new CopyOnWriteArrayList<>();

    /// Uses the system clock.
    public MemoryStorage() {
        this(Clock.systemUTC());
    }

    /// @param clock Decides when leases end. Any [Clock] will do.
    public MemoryStorage(InstantSource clock) {
        this.clock = requireNonNull(clock, "clock");
    }

    @Override
    public void subscribe(Consumer<StorageEvent> events) {
        subscribers.add(requireNonNull(events, "events"));
    }

    @Override
    public StoredEntry insert(String group, Map<String, String> searchMap, SerializedObject content, Duration lease) {
        var entry = new StoredEntry(lastId.incrementAndGet(), group, searchMap, content, endOf(lease));
        groups.computeIfAbsent(group, _ -> new ConcurrentSkipListMap<>()).put(entry.id(), entry);
        publish(AVAILABLE, entry);
        return entry;
    }

    @Override
    public Optional<StoredEntry> find(String group, Map<String, String> template) {
        return matching(group, template).findFirst();
    }

    /// An entry may be taken by others after it was found. The search then goes on with the next one.
    @Override
    public Optional<StoredEntry> take(String group, Map<String, String> template) {
        return matching(group, template)
            .flatMap(entry -> remove(entry.id(), TAKEN).stream())
            .findFirst();
    }

    @Override
    public Optional<StoredEntry> findById(long id) {
        return groups.values().stream()
            .flatMap(entries -> Stream.ofNullable(entries.get(id)))
            .filter(this::isAlive)
            .findFirst();
    }

    @Override
    public boolean cancel(long id) {
        return remove(id, EXPIRED).isPresent();
    }

    @Override
    public boolean renew(long id, Duration lease) {
        var renewed = groups.values().stream()
            .flatMap(entries -> Stream.ofNullable(entries.computeIfPresent(id, (_, entry) -> renewIfAlive(entry, lease))))
            .filter(this::isAlive)
            .findFirst();
        renewed.ifPresent(entry -> publish(RENEWED, entry));
        return renewed.isPresent();
    }

    /// Only removes an entry which is unchanged, as it may be renewed at the same time.
    @Override
    public int removeExpired() {
        var removed = groups.values().stream()
            .flatMap(entries -> entries.values().stream()
                .filter(entry -> !isAlive(entry))
                .filter(entry -> entries.remove(entry.id(), entry)))
            .toList();
        removed.forEach(entry -> publish(EXPIRED, entry));
        return removed.size();
    }

    @Override
    public long size() {
        return groups.values().stream().mapToLong(Map::size).sum();
    }

    @Override
    public void close() {
        subscribers.clear();
        groups.clear();
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + size() + " entries in " + groups.size() + " groups]";
    }

    private Stream<StoredEntry> matching(String group, Map<String, String> template) {
        return groups.getOrDefault(group, Map.of()).values().stream()
            .filter(entry -> entry.searchMap().entrySet().containsAll(template.entrySet()))
            .filter(this::isAlive);
    }

    private Optional<StoredEntry> remove(long id, Kind reason) {
        var removed = groups.values().stream()
            .flatMap(entries -> Stream.ofNullable(entries.remove(id)))
            .findFirst();
        removed.ifPresent(entry -> publish(reason, entry));
        return removed;
    }

    private StoredEntry renewIfAlive(StoredEntry entry, Duration lease) {
        return isAlive(entry)
            ? new StoredEntry(entry.id(), entry.group(), entry.searchMap(), entry.content(), endOf(lease))
            : entry;
    }

    private boolean isAlive(StoredEntry entry) {
        return !entry.liveUntil().isBefore(clock.instant());
    }

    private Instant endOf(Duration lease) {
        var now = clock.instant();
        return lease.compareTo(Duration.between(now, END_OF_TIME)) < 0 ? now.plus(lease) : END_OF_TIME;
    }

    private void publish(Kind kind, StoredEntry entry) {
        var event = StorageEvent.of(kind, entry);
        subscribers.forEach(subscriber -> subscriber.accept(event));
    }
}
