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

package org.semispace.storage.tests;

import module java.base;
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.semispace.spi.SerializedObject;
import org.semispace.spi.SpaceStorage;
import org.semispace.spi.StorageEvent;
import static org.semispace.spi.StorageEvent.Kind.AVAILABLE;
import static org.semispace.spi.StorageEvent.Kind.EXPIRED;
import static org.semispace.spi.StorageEvent.Kind.RENEWED;
import static org.semispace.spi.StorageEvent.Kind.TAKEN;
import org.semispace.spi.StoredEntry;
import org.tabletest.junit.TableTest;

import static java.util.stream.Collectors.toSet;

/// What every [SpaceStorage] must do. Extend it in a test of the storage.
public abstract class SpaceStorageContract {

    private static final String GROUP = "orders";

    private static final Map<String, String> ANY = Map.of();

    private static final SerializedObject CONTENT = new SerializedObject("org.example.Order", "{\"name\":\"a\"}");

    /// Short, as some storages have to wait until it is over.
    private static final Duration SHORT = Duration.ofMillis(200);

    private static final Duration PAST_SHORT = SHORT.plusMillis(50);

    private static final Duration LONG = Duration.ofHours(1);

    private static final Duration FOREVER = Duration.ofSeconds(Long.MAX_VALUE);

    private static final int THREADS = 8;

    private final BlockingQueue<StorageEvent> events = new LinkedBlockingQueue<>();

    private SpaceStorage storage;

    /// @return A storage without entries, which nobody subscribes to
    protected abstract SpaceStorage createStorage();

    /// Move the clock of the storage, or wait if that is not possible.
    protected abstract void letTimePass(Duration duration);

    /// How many entries each thread inserts in the tests of concurrent use. Choose fewer if the storage is slow.
    protected int entriesPerThread() {
        return 400;
    }

    @BeforeEach
    void openStorage() {
        storage = createStorage();
        storage.subscribe(events::add);
    }

    @AfterEach
    void closeStorage() {
        storage.close();
    }

    @Test
    void foundEntryIsTheOneInserted() {
        var inserted = storage.insert(GROUP, Map.of("name", "a"), CONTENT, LONG);

        assertEquals(GROUP, inserted.group());
        assertEquals(Map.of("name", "a"), inserted.searchMap());
        assertEquals(CONTENT, inserted.content());
        assertEquals(Optional.of(inserted), storage.find(GROUP, ANY));
        assertEquals(Optional.of(inserted), storage.findById(inserted.id()));
        assertEquals(1, storage.size());
    }

    @DisplayName("All properties of the template must be in the entry")
    @TableTest("""
        Scenario                      | Entry                | Template             | Found?
        Same properties               | [name: a, status: b] | [name: a, status: b] | true
        Some of the properties        | [name: a, status: b] | [status: b]          | true
        No properties                 | [name: a, status: b] | [:]                  | true
        Another value                 | [name: a, status: b] | [name: x]            | false
        One of two values is another  | [name: a, status: b] | [name: a, status: x] | false
        Property not in entry         | [name: a]            | [name: a, status: b] | false
        Start of the value            | [name: abc]          | [name: ab]           | false
        Another case                  | [name: a]            | [name: A]            | false
        Entry without properties      | [:]                  | [name: a]            | false
        """)
    void templateIsMatched(Map<String, String> entry, Map<String, String> template, boolean found) {
        storage.insert(GROUP, entry, CONTENT, LONG);

        assertEquals(found, storage.find(GROUP, template).isPresent());
        assertEquals(found, storage.take(GROUP, template).isPresent());
    }

    @Test
    void entryIsOnlyFoundInItsOwnGroup() {
        storage.insert(GROUP, Map.of("name", "a"), CONTENT, LONG);

        assertEquals(Optional.empty(), storage.find("customers", ANY));
        assertEquals(Optional.empty(), storage.take("customers", ANY));
    }

    @Test
    void entryIsGoneWhenTaken() {
        var inserted = storage.insert(GROUP, ANY, CONTENT, LONG);

        assertEquals(Optional.of(inserted), storage.take(GROUP, ANY));

        assertGone(inserted);
        assertEquals(0, storage.size());
    }

    @Test
    void entryIsGoneWhenCancelled() {
        var cancelled = storage.insert(GROUP, ANY, CONTENT, LONG);
        assertTrue(storage.cancel(cancelled.id()));

        assertGone(cancelled);
        assertFalse(storage.cancel(cancelled.id()));
        assertEquals(0, storage.size());
    }

    @Test
    void expiredEntryIsGoneAlsoBeforeItIsRemoved() {
        var expired = storage.insert(GROUP, ANY, CONTENT, SHORT);

        letTimePass(PAST_SHORT);

        assertGone(expired);
    }

    @Test
    void onlyExpiredEntriesAreRemoved() {
        storage.insert(GROUP, ANY, CONTENT, SHORT);
        storage.insert("customers", ANY, CONTENT, SHORT);
        var alive = storage.insert(GROUP, ANY, CONTENT, LONG);

        letTimePass(PAST_SHORT);

        assertEquals(2, storage.removeExpired());
        assertEquals(0, storage.removeExpired());
        assertEquals(1, storage.size());
        assertEquals(Optional.of(alive), storage.find(GROUP, ANY));
    }

    @Test
    void renewalReplacesTheLease() {
        var extended = storage.insert(GROUP, Map.of("name", "extended"), CONTENT, SHORT);
        var shortened = storage.insert(GROUP, Map.of("name", "shortened"), CONTENT, LONG);

        assertTrue(storage.renew(extended.id(), LONG));
        assertTrue(storage.renew(shortened.id(), SHORT));
        letTimePass(PAST_SHORT);

        var found = storage.findById(extended.id()).orElseThrow();
        assertEquals(extended.searchMap(), found.searchMap());
        assertEquals(extended.content(), found.content());
        assertTrue(found.liveUntil().isAfter(extended.liveUntil()));
        assertGone(shortened);
    }

    @Test
    void longestPossibleLeaseLastsAsLongAsPossible() {
        var inserted = storage.insert(GROUP, ANY, CONTENT, FOREVER);
        var renewed = storage.insert(GROUP, ANY, CONTENT, SHORT);
        assertTrue(storage.renew(renewed.id(), FOREVER));

        letTimePass(PAST_SHORT);

        assertEquals(0, storage.removeExpired());
        Stream.of(inserted, renewed)
            .map(entry -> storage.findById(entry.id()).orElseThrow())
            .forEach(entry -> assertDoesNotThrow(() -> entry.liveUntil().toEpochMilli()));
    }

    @Test
    void eventsTellWhatHappened() throws Exception {
        var taken = storage.insert(GROUP, Map.of("name", "a"), CONTENT, SHORT);
        assertEquals(StorageEvent.of(AVAILABLE, taken), nextEvent());

        storage.renew(taken.id(), LONG);
        var renewed = storage.findById(taken.id()).orElseThrow();
        assertEquals(StorageEvent.of(RENEWED, renewed), nextEvent());

        storage.take(GROUP, ANY);
        assertEquals(StorageEvent.of(TAKEN, renewed), nextEvent());

        var cancelled = storage.insert(GROUP, ANY, CONTENT, LONG);
        assertEquals(StorageEvent.of(AVAILABLE, cancelled), nextEvent());
        storage.cancel(cancelled.id());
        assertEquals(StorageEvent.of(EXPIRED, cancelled), nextEvent());

        var expired = storage.insert(GROUP, ANY, CONTENT, SHORT);
        assertEquals(StorageEvent.of(AVAILABLE, expired), nextEvent());
        letTimePass(PAST_SHORT);
        storage.removeExpired();
        assertEquals(StorageEvent.of(EXPIRED, expired), nextEvent());

        assertTrue(events.isEmpty(), () -> "Not expected: " + events);
    }

    @Test
    void entryCanBeFoundWhenItIsToldToBeAvailable() throws Exception {
        var found = new LinkedBlockingQueue<Optional<StoredEntry>>();
        storage.subscribe(event -> found.add(storage.findById(event.id())));

        var inserted = storage.insert(GROUP, ANY, CONTENT, LONG);

        assertEquals(Optional.of(inserted), found.poll(10, TimeUnit.SECONDS));
    }

    @Test
    void eachSubscriberGetsTheEvent() throws Exception {
        var others = new LinkedBlockingQueue<StorageEvent>();
        storage.subscribe(others::add);

        var inserted = storage.insert(GROUP, ANY, CONTENT, LONG);

        assertEquals(StorageEvent.of(AVAILABLE, inserted), nextEvent());
        assertEquals(StorageEvent.of(AVAILABLE, inserted), others.poll(10, TimeUnit.SECONDS));
    }

    @Test
    void eachEntryIsTakenOnce() throws Exception {
        var inserted = inParallel(() -> insertMany(LONG)).stream().flatMap(List::stream).toList();
        assertEquals(THREADS * entriesPerThread(), idsOf(inserted).size(), "Ids must be unique");

        var taken = inParallel(this::takeAll).stream().flatMap(List::stream).toList();

        assertEquals(inserted.size(), taken.size());
        assertEquals(idsOf(inserted), idsOf(taken));
        assertEquals(0, storage.size());
    }

    @Test
    void eachExpiredEntryIsRemovedOnce() throws Exception {
        insertMany(SHORT);
        letTimePass(PAST_SHORT);

        var removed = inParallel(storage::removeExpired);

        assertEquals(entriesPerThread(), removed.stream().mapToInt(Integer::intValue).sum());
        var expired = new ArrayList<Long>();
        for (int i = 0; i < 2 * entriesPerThread(); i++) {
            var event = nextEvent();
            if (event.kind() == EXPIRED) {
                expired.add(event.id());
            }
        }
        assertEquals(entriesPerThread(), expired.size());
        assertEquals(entriesPerThread(), Set.copyOf(expired).size());
        assertTrue(events.isEmpty(), () -> "Not expected: " + events);
    }

    private void assertGone(StoredEntry entry) {
        assertEquals(Optional.empty(), storage.find(entry.group(), entry.searchMap()));
        assertEquals(Optional.empty(), storage.take(entry.group(), entry.searchMap()));
        assertEquals(Optional.empty(), storage.findById(entry.id()));
        assertFalse(storage.renew(entry.id(), LONG));
    }

    private StorageEvent nextEvent() throws InterruptedException {
        var event = events.poll(10, TimeUnit.SECONDS);
        assertNotNull(event, "Event did not arrive");
        return event;
    }

    private List<StoredEntry> insertMany(Duration lease) {
        return IntStream.range(0, entriesPerThread())
            .mapToObj(_ -> storage.insert(GROUP, ANY, CONTENT, lease))
            .toList();
    }

    private List<StoredEntry> takeAll() {
        return Stream.generate(() -> storage.take(GROUP, ANY))
            .takeWhile(Optional::isPresent)
            .flatMap(Optional::stream)
            .toList();
    }

    private static Set<Long> idsOf(List<StoredEntry> entries) {
        return entries.stream().map(StoredEntry::id).collect(toSet());
    }

    /// Run the task in several threads, which start at the same time.
    private static <T> List<T> inParallel(Callable<T> task) throws Exception {
        var start = new CyclicBarrier(THREADS);
        try (var executor = Executors.newFixedThreadPool(THREADS)) {
            var tasks = Collections.nCopies(THREADS, (Callable<T>) () -> {
                start.await();
                return task.call();
            });
            var results = new ArrayList<T>();
            for (var result : executor.invokeAll(tasks)) {
                results.add(result.get());
            }
            return results;
        }
    }
}
