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
| `semispace-storage-memory` | Today's `HolderContainer` and `HolderElement` | `semispace-spi` |
| `semispace-storage-tests` | Contract tests that every storage must pass | `semispace-spi`, JUnit |
| `semispace-storage-postgresql` (future) | JSONB storage with push | `semispace-spi`, JDBC driver |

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
    void start(Consumer<StorageEvent> events);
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

**Today:** `SemiSpace` uses `HolderContainer` directly.

1. Write the contract tests in `semispace-storage-tests`: matching, expiry, renewal, cancel, unique ids, and that
   exactly one of many concurrent `take` calls gets an element. The time cannot be moved in a database, so let each
   storage supply how to let time pass: the memory storage advances a `MutableClock`, while PostgreSQL has to wait.
2. Implement `SpaceStorage` in memory on top of the existing classes, and let `SemiSpace` use only the interface.
   Three things need to change on the way:
   - **Matching** moves from `SemiSpace.findLeaseForTemplate` to the storage, so a database can use an index. The rule
     is unchanged: all entries in the template map must be in the search map. Building that map stays in main.
   - **Take** is currently a find followed by a remove, with a retry. It becomes one atomic operation.
   - **Renew** currently changes the `Holder` object directly with `setLiveUntil`, which a database would never see.
     It becomes `renew(id, lease)`.
3. Move the implementation to `semispace-storage-memory`, package `org.semispace.storage.memory`. It has a constructor
   which accepts a `Clock`, and one without arguments which uses the system clock.
4. Inject it with a builder, and use `ServiceLoader` as in A:
   `SemiSpace.builder().serializer(..).storage(..).build()`.
5. Decide what to do with public methods that expose storage details: `writeToElements`, `readHolderById`,
   `findOrWaitLeaseForTemplate` and `findAllHolderIds`. They were made for modules that no longer exist.
6. Let the spaces of `DistributedSpaceTest` share a `SpaceStorage` instead of a `HolderContainer`, so section F can run
   the same tests with PostgreSQL.

**Done when:** `semispace-main` does not mention `Holder*`, and the in-memory storage passes the contract tests.

---

## C. Events and waiting

Can be done in the current code, before any module is split out. It is the most important preparation for push.

**Today:**

- **Waiting is tied to the in-memory storage.** A waiting `read` or `take` is woken by each element added of the same
  type, through `HolderContainer.waitHolder`. A database has no such method, and would need its own way of waiting.
  (Earlier, the wait was skipped if a non-matching element was present, which gave millions of lookups. This is fixed.)
- **Events stay in the space where they occur.** Spaces which share elements act as one distributed space for `read` and
  `take`, but a listener is not notified of what is written in another space.

`DistributedSpaceTest` covers what works today: two spaces with an admin each, which share elements.

Steps. Do step 4 first: when `read` and `take` wait for events, they would otherwise not be woken by an element written
in another space, which they are today.

1. Let blocking `read` and `take` wait for events, in the same way for all storages: register the waiter, look once,
   then look again when an available-event matches the template. Registering *before* looking avoids missing an element
   written in between.
2. Add a slow fallback lookup, such as every few seconds, for events lost with a connection.
3. Remove `waitHolder`.
4. Let events originate from the storage (`StorageEvent`) and not from `SemiSpace` after a write. Until B is done, an
   adapter around `HolderContainer` does this. Listeners are then notified of what happens in all spaces with the same
   storage. Add `listenerIsNotifiedOfElementWrittenElsewhere` to `DistributedSpaceTest`, which must fail before this
   step. Also test that a listener gets each event once, and not once for each space. Remove the TODO about this in the
   constructor of `SemiSpace`.

**Define and document** what listeners can expect, as this must hold for both storages: order, whether an event can
arrive twice, and that the element may be gone when the event arrives.

**Done when:** waiting works without `waitHolder`, still with only a handful of lookups, and `DistributedSpaceTest`
passes, including notification of elements written in another space.

---

## D. Startup

**Today:** at startup, `SemiSpaceAdmin` looks for other spaces, elects a master and calculates clock skew, using
messages in the space itself. This takes about 3.5 seconds, also for a single space. A shared database makes most of it
unnecessary.

1. Find out why startup time matters to the tests. An attempt to skip the master time query brought startup down to
   1 second, but made 6 tests fail each time (`HolderContainerTest`, `SemiSpaceTest.testNotificationStatistics`).
   The cause was not found. It may be simpler to find when section T is done, as tests then do not share a space.
2. Separate the thread pool and the periodic harvest from master election and clock skew.
3. Let the storage decide what the time is: the injected `Clock` in memory, and the database clock in PostgreSQL. Clock skew between servers is then no longer relevant.
4. Make election and skew optional, and off by default. Consider removing them, as they were made for Terracotta.

**Done when:** `retrieveSpace()` is close to immediate, and tests do not depend on the delay.

---

## E. Release

When all the sections above are done.

1. Release as 2.1.0. Imports and dependencies change, so the release notes must state this clearly.
2. Update the README, `changes.apt`, the site, and the `module-info` and surefire `--add-opens` settings.
3. Write a short migration guide: new dependencies, new package for `JacksonSerializer`.
4. Check that release, javadoc and JaCoCo aggregation work with several modules.

---

## F. PostgreSQL (future)

A new module only. If `semispace-main` has to change, the contract was wrong.

1. **Table:** id, group, type, `content jsonb`, `search jsonb`, `live_until timestamptz`. The search map gets its own
   column with a GIN index. `search @> template` is then the same rule as in memory.
2. **Take:** `DELETE .. WHERE id = (SELECT .. FOR UPDATE SKIP LOCKED LIMIT 1) RETURNING ..`, so several servers never
   take the same element.
3. **Push:** `LISTEN` / `NOTIFY`, with these limits:
   - The payload must be less than 8000 bytes. Send an id, not the element.
   - Nothing is delivered to a disconnected client. Keep events in a table, and catch up when reconnected. Ids may be
     committed out of order, so "all ids after the last seen" is not enough.
   - Events for taken and expired elements need the search map after the row is deleted. The event table provides it.
   - It needs a dedicated connection, not one from a pool in transaction mode.
4. **Startup check:** refuse serializers which do not have media type `application/json`.
5. **Known limitation:** JSONB does not accept the character `\u0000` in strings.
6. Run `semispace-storage-tests` against a real database with Testcontainers, including two spaces on one database.

---

## Decisions needed

| Question | Suggestion |
|---|---|
| Can the next version break imports and dependencies? | **Decided:** yes, in 2.1.0. Java modules force new package names anyway. |
| Should `semispace-main` bring in Jackson and memory storage by default? | **Decided:** no. Applications add two dependencies, and swap one of them for PostgreSQL. |
| Can master election and clock skew be removed? | Yes, unless someone still runs several spaces against shared storage. |
| Should XML still be supported? | Yes for memory storage, but not for PostgreSQL. |
| Should `SpaceStorage` keep `java.time.Duration`, while the public API uses milliseconds? | Yes. `SemiSpace` converts in one place. |
