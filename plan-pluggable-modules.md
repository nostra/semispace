# Plan: pluggable serialization and storage

**Goal:** `semispace-main` holds the tuple space logic only. Serialization and storage are separate modules that are
injected. A later PostgreSQL module (JSONB, push-based notification) can then replace the in-memory storage without
changes in `semispace-main` or in application code, other than dependency and configuration.

## Target modules

| Module | Contents | Depends on |
|---|---|---|
| `semispace-spi` | Serializer and storage contracts, `org.semispace.exception` | nothing |
| `semispace-main` | `SemiSpace`, leases, listeners, actors, admin | `semispace-spi` |
| `semispace-serializer-jackson` | `JacksonSerializer`, `TypeAllowlist` | `semispace-spi`, Jackson |
| `semispace-storage-memory` | `MemoryStorage`, which replaces `HolderContainer` and `HolderElement` | `semispace-spi` |
| `semispace-storage-tests` | Contract tests that every storage must pass | `semispace-spi`, JUnit, TableTest |
| `semispace-storage-postgresql` | JSONB storage with push | `semispace-spi`, JDBC driver, Jackson |

A separate SPI module is needed because the tests in `semispace-main` need a real serializer and storage. If those
modules depended on `semispace-main`, Maven would refuse the cycle, also in test scope.

## Order and independence

```
0. Contracts (done) ── A. Serialization (done) ── T. Time (done) ──┬── B. Storage ────────────┐
                                                                   ├── C. Events and waiting ─┼── E. Release ── F. PostgreSQL
                                                                   └── D. Startup ────────────┘
```

- Section T comes before the rest. It makes tests of expiry fast and reliable, which B, C and D all benefit from.
- After that, B, C and D can be done in any order. Each ends with a green build and can be merged alone.
- They all edit `SemiSpace.java`, so expect small merge conflicts if they are done at the same time.

---

## 0. Contracts

**Status:** implemented in `semispace-spi`. The Java sources there replace the sketch below.

Small, with no change in behaviour.

1. Create `semispace-spi` with package `org.semispace.spi`.
2. Move the whole package `org.semispace.exception` to it, with an unchanged name. Java modules do not allow a package
   to be split between modules, so it is all or nothing. `semispace-main` uses `requires transitive org.semispace.spi`.
3. Add the types that A and B share. This is what makes the two independent:

```java
public record SerializedObject(String type, String content) {}

public interface SemiSpaceSerializer {
    SerializedObject serialize(Object object);
    <T> T deserialize(SerializedObject serialized, Class<T> expected);
    String mediaType();             // "application/json" or "application/xml"
}

public interface SpaceStorage extends AutoCloseable {
    void subscribe(Consumer<StorageEvent> events);       // once by each space
    StoredEntry insert(String group, Map<String, String> searchMap, SerializedObject content, Duration lease);
    Optional<StoredEntry> find(String group, Map<String, String> template);
    Optional<StoredEntry> take(String group, Map<String, String> template);   // atomic
    Optional<StoredEntry> findById(long id);
    boolean cancel(long id);
    boolean renew(long id, Duration lease);
    int removeExpired();
    long size();
}
```

`StoredEntry` has id, group, search map, `SerializedObject` and expiry. `StorageEvent` has kind
(available, taken, expired, renewed), id, group, search map and expiry.

**Done when:** the modules build, and existing tests pass unchanged.

---

## A. Serialization

**Status:** implemented in `semispace-serializer-jackson`. The old `SemiSpaceSerializer` was replaced without an adapter.

**Today:** `SemiSpace` finds `JacksonSerializer` with `Class.forName`. The stored value is JSON within JSON:
`{"className":"P$Item","payload":"{\"n\":5}"}`. In a JSONB column the payload would just be a string, impossible to
query or index.

1. Separate type and content: the serializer returns `SerializedObject`, and the `JacksonObject` envelope is removed.
   Only in-memory data exists, so there is nothing to migrate.
2. Replace the old `SemiSpaceSerializer` (`objectToXml`, `xmlToObject`) with the one in `semispace-spi`. Keep the old interface as
   deprecated, with an adapter, if others are known to implement it.
3. Until B is done, let `Holder` keep a `SerializedObject` instead of the `xml` string.
4. Move `JacksonSerializer` and `TypeAllowlist` to `semispace-serializer-jackson`, in the new package
   `org.semispace.serializer.jackson`. **Breaking:** the import changes for applications.
5. Inject it: `SemiSpace.retrieveSpace(serializer)` remains. `retrieveSpace()` without arguments finds the serializer
   with `ServiceLoader`, and fails with a clear message if there are none, or more than one.
6. Remove Jackson from the `semispace-main` POM (apart from test scope) and from `requires`. Keep `opens` for the
   packages with actor and admin messages, as Jackson still reads them.
7. Move the serializer tests along. Tests which use `ActorMessage` or `ActorManifest` remain in `semispace-main`.

**Keep:** the allowlist must be checked against `SerializedObject.type` before the class is loaded.

**Done when:** `semispace-main` has no Jackson import outside of tests, and a trivial non-Jackson serializer can be used
in a test.

---

## T. Time

**Goal:** the unit of a duration can be seen from its name, and tests decide what the time is instead of sleeping.

**Today:** all parameters named `duration` are in milliseconds, but only some of the comments say so. The same value is
also called `timeout` and `leaseTimeMs`. The time is read with `System.currentTimeMillis()` in `SemiSpaceAdmin` and
`ScheduledSemiSpaceHarvester`. The tests have 31 calls to `Thread.sleep`.

### T1. Names

**Status:** done.

No change in behaviour. Renaming a parameter does not break users.

1. Put the unit in the names, in the same style as the existing `actorLifeMs`:
   - `durationMs` is how long something **lives**: `write`, `notify` and `renew`.
   - `timeoutMs` is how long to **wait**: `read`, `take`, `findOrWaitLeaseForTemplate`, `waitHolder` and
     `SemiBlockingListener.block`.
2. State the unit in the documentation of `SemiSpaceInterface`, `SemiLease`, and the constant `SemiSpace.ONE_DAY`.
3. Document that `liveUntil` and `calculateTime()` are points in time, in milliseconds since 1970.

**Not in milliseconds**, and not to be renamed:
- `lease` in `SpaceStorage` is a `java.time.Duration`. The type carries the unit.
- Fixed times given together with `TimeUnit.SECONDS`: the 10 second limit of a write, thread pools and shutdown, and the
  harvest, which starts after 60 seconds and runs each 15 seconds.

### T2. Separate "what time is it" from "how long have I waited"

**Status:** done.

This must be done before the clock is injected. `findOrWaitLeaseForTemplate` uses the same time for both. With a clock
that stands still, a `read` which finds nothing would never return.

1. Measure the waiting time with `System.nanoTime()`. Leases use the clock.
2. Measure the duration in `SemiSpaceAdmin.fireUpConnection` in the same way.

This also corrects a weakness: today, a `read` waits too long or too short if the system time, or the clock skew, is
changed while it waits.

### T3. Inject the clock

**Status:** done.

1. Let `SemiSpaceAdmin` have a `java.time.Clock`. The existing constructor uses `Clock.systemUTC()`, and a new one accepts
   a clock. `calculateTime()` becomes `clock.millis() - clockSkew`.
2. Use the same clock for the master time in `SemiSpaceAdmin`, and in `ScheduledSemiSpaceHarvester`.
3. Make `ListenerHolder.liveUntil` volatile. It is changed by one thread and read by others.

**Done when:** `currentTimeMillis` is not used in `src/main`.

### T4. Let a test have its own space

**Status:** done. Use `ClockAdmin.spaceWith(clock)` in the tests of `semispace-main`.

`SemiSpace`, `HolderContainer` and `EventDistributor` are singletons shared by all tests. A test that moves the clock
would make the elements of other tests expire.

1. Make `HolderContainer` an ordinary instance owned by `SemiSpace`. (Moved from section B.)
2. Let `SemiSpace` send events to its own listeners, and remove `EventDistributor`. (Moved from section C.)
3. Add a package-private way to create a `SemiSpace` with a given serializer and admin. `retrieveSpace()` still returns
   the one shared space, and there is no new public API.
4. Add a small `SemiSpaceAdminInterface` for tests, with a clock and a thread pool only. The real one takes about 3.5
   seconds to start, which is too much for each test.

### T5. Use it in tests

**Status:** done. Use `Await.until(..)` to wait for another thread.

1. Use `MutableClock` in the test sources, which has `advance(Duration)`. (Added in T3.)
2. Replace `Thread.sleep` where a test waits for something to **expire**: leases and listeners in `SemiSpaceTest`,
   `SpaceTest` and `TerraSpaceTest`. Call `harvest()` directly.
3. Do **not** use the clock where a test waits for another **thread**, such as in the tests of actors and notifications.
   Wait for a `CountDownLatch` or similar.
4. Test the exact limit, which has not been possible until now: an element is alive at `liveUntil`, and expired one
   millisecond later.
5. Keep a few tests with the system clock, to see that the default works.

**Done when:** no test sleeps in order to make something expire, and the suite passes repeatedly.

---

## B. Storage

**Status:** `SemiSpace` only uses `SpaceStorage`. `Holder*` is removed.

1. **Done.** The contract tests are in `SpaceStorageContract` in `semispace-storage-tests`: matching, expiry, renewal,
   cancel, unique ids, events, and that exactly one of many concurrent `take` calls gets an element. Each storage
   supplies how to let time pass, as the time cannot be moved in a database. The module has no `module-info`, as
   TableTest is not a named module.
2. **Done.** `MemoryStorage` in `semispace-storage-memory`, package `org.semispace.storage.memory`. It is written anew
   instead of on top of `HolderContainer`, which `SemiSpace` still uses. It has a constructor which accepts a clock, and
   one without arguments which uses the system clock.
3. **Done.** `SemiSpace` uses only the interface, and `Holder*` is removed. The changes in behaviour:
   - Expired elements are no longer removed when a search comes across them, but by the harvest every 15 seconds. The
     event about it, and `numberOfSpaceElements`, may therefore be later.
   - An expired element can no longer be renewed, also if it is not removed yet.
   - The storage decides when elements expire. The clock of the admin, with its clock skew, only decides about listeners.
4. **Done, without a builder.** The storage is found with `ServiceLoader`, or supplied to
   `retrieveSpace(serializer, storage)`. A builder can be added if there will be more to configure.
5. **Done.** `writeToElements` is private, `readHolderById` is replaced by `findById`, and `findAllHolderIds` is
   removed. `findOrWaitLeaseForTemplate` is private.
6. **Done.** The spaces of `DistributedSpaceTest` share a `SpaceStorage`, so section F can run the same tests with
   PostgreSQL.

**Done when:** `semispace-main` does not mention `Holder*`, and the in-memory storage passes the contract tests.

---

## C. Events and waiting

Can be done in the current code, before any module is split out. It is the most important preparation for push.

**Today:**

- **Waiting is done with events.** A waiting `read` or `take` is only woken by elements which match, and also searches
  every 2 seconds in case an event was lost. (Steps 1 and 2, done.)
- **Events come from the elements.** Listeners are notified of what happens in all spaces with the same elements. (Step
  4, done.)

`DistributedSpaceTest` covers what works today: two spaces with an admin each, which share elements.

Steps. Step 4 was done first, as `read` and `take` would otherwise not be woken by an element written in another space.

1. **Done.** Blocking `read` and `take` wait for events, in the same way for all storages. A `Waiter` is registered
   *before* the first search, to avoid missing an element written in between.
2. **Done.** Search every 2 seconds without being woken (`FALLBACK_SEARCH_MS`), for events lost with a connection.
3. **Done.** `waitHolder` is removed, with what only it used in `HolderContainer` and `HolderElement`.
4. **Done.** Events originate from the storage (`StorageEvent`) and not from `SemiSpace` after a write. Until B is done,
   `HolderContainer` does this, by means of `subscribe`. `DistributedSpaceTest` tests that listeners are notified of
   elements written elsewhere, and get each event once, and not once for each space.

**Done:** What listeners can expect is documented in `SemiEventListener`, and what a storage must do in
`SpaceStorage.subscribe`. There is no order, an event never arrives twice but may be lost, and the element may be gone when
the event arrives.

**Done when:** waiting works without `waitHolder`, still with only a handful of lookups, and `DistributedSpaceTest`
passes, including notification of elements written in another space.

---

## D. Startup

**Status:** done. Startup used to take about 3.5 seconds, as `SemiSpaceAdmin` looked for other spaces, elected a master
and calculated clock skew, using messages in the space itself.

1. **Done.** The 6 tests which failed in an earlier attempt to make startup faster, no longer do. They got a space of
   their own in section T.
2. **Done.** `SemiSpaceAdmin` has the thread pool, the clock for listeners, and the periodic harvest. All spaces with
   the same storage harvest, and not only the master.
3. **Done.** The storage decides what the time is: the injected clock in memory, and the database clock in PostgreSQL.
4. **Done.** Election and clock skew are removed.

**Done when:** `retrieveSpace()` is close to immediate, and tests do not depend on the delay.

---

## E. Release

**Status:** done. 2.1.0 is released.

1. Release as 2.1.0. Imports and dependencies change, so the release notes must state this clearly.
2. Update the README, `changes.apt`, the site, and the `module-info` and surefire `--add-opens` settings.
3. Write a short migration guide: new dependencies, new package for `JacksonSerializer`.
4. Check that release, javadoc and JaCoCo aggregation work with several modules.

---

## F. PostgreSQL

A new module only, in version 2.1.1-SNAPSHOT for now. If `semispace-main` has to change, the contract was wrong.

Decided:
- The application supplies a `DataSource`, and gives the storage to `retrieveSpace(serializer, storage)`. `ServiceLoader`
  is not used, as it cannot supply the address of a database.
- The table is in `META-INF/semispace/postgresql.sql`, for use with a migration tool. The storage does not create it. The
  script can be run several times.
- Events are sent with `LISTEN` / `NOTIFY`. Logical replication would not lose events when a server is disconnected, but
  needs `wal_level=logical`, extra rights, and a slot for each server, which fills the disk if the server is gone.
- There is no table of events, and no catching up after a broken connection. The contract allows events to be lost.

### F1. Storage and events

**Status:** done. `PostgresqlStorageTest` runs the contract tests with Testcontainers, and needs Docker.

1. Each operation is one statement, which changes the table and calls `pg_notify`. The event is sent when it is committed.
2. All events are received through the database, also by the storage which sent them. Each space thus gets them once.
3. `take` uses `FOR UPDATE SKIP LOCKED`, so that several servers never take the same element.
4. The channel is named after the id of the table, so that spaces in different schemas are kept apart.
5. JSONB changes the formatting of the content. Jackson therefore writes it in a canonical format when it is read: sorted
   properties, no whitespace, and no exponents in numbers.
6. Statements are not prepared on the server, and the GIN index has `fastupdate = off`. Searches were otherwise 20 times
   slower or more with 20 000 elements.

### F2. Robust events

**Status:** done.

1. **Done.** The storage connects again when the connection which receives events is broken, and tries each second while the
   database is down. An idle connection is checked each 10 seconds. Listeners miss what happens in the meantime.
2. **Done.** Events with a large search map. A message must be less than 8000 bytes, so an event is split into several, which
   the receiver joins. PostgreSQL delivers the messages of a transaction together and in order.

### F3. The whole space

**Status:** done.

1. `SpaceStorage.supports(mediaType)` lets a storage refuse a serializer when the space is created. This was missing in the
   contract, and is the only change needed in `semispace-main`. PostgreSQL only supports `application/json`.
2. `DistributedSpaceContract` has the tests of two spaces which share elements. `PostgresqlSpaceTest` runs them with one
   storage object for each space, so that they only have the database in common.
3. Measured with 20 000 elements, 8 threads, and the database in Docker on an M1 without waiting for the disk: about 4600
   writes, 7900 reads and 4000 takes per second. A `take` waiting in another space gets a new element after 3 ms.
4. `SemiSpace` puts `class` in the search map, although it is also the group. This makes searches about 10 % slower, and is
   left as it is.

### F4. Documentation

1. README, `changes.apt` and the site.
2. **Known limitations:** JSONB does not accept the character `\u0000` in strings. Transactions which use `NOTIFY` are
   committed one at a time. The first searches after a large number of writes to an empty table are slow, until autovacuum
   has analyzed the table.

---

## Decisions needed

| Question | Suggestion |
|---|---|
| Can the next version break imports and dependencies? | **Decided:** yes, in 2.1.0. Java modules force new package names anyway. |
| Should `semispace-main` bring in Jackson and memory storage by default? | **Decided:** no. Applications add two dependencies, and swap one of them for PostgreSQL. |
| Can master election and clock skew be removed? | **Decided:** yes, both are removed in 2.1.0. |
| Should XML still be supported? | Yes for memory storage, but not for PostgreSQL. |
| Should `SpaceStorage` keep `java.time.Duration`, while the public API uses milliseconds? | Yes. `SemiSpace` converts in one place. |
