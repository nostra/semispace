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
0. Contracts ──┬── A. Serialization ──┐
               ├── B. Storage ────────┼── E. Release ── F. PostgreSQL
C. Events and waiting ────────────────┤
D. Startup and time ──────────────────┘
```

- Only section 0 must come first, and only for A and B. C and D can start right away.
- A, B, C and D can be done in any order. Each ends with a green build and can be merged alone.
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

## B. Storage

**Today:** `SemiSpace` uses `HolderContainer` directly. It is a static singleton, which also makes
`HolderContainerTest` depend on other tests cleaning up.

1. Make `HolderContainer` an ordinary instance owned by `SemiSpace`.
2. Write the contract tests in `semispace-storage-tests`: matching, expiry, renewal, cancel, unique ids, and that
   exactly one of many concurrent `take` calls gets an element.
3. Implement `SpaceStorage` in memory on top of the existing classes, and let `SemiSpace` use only the interface.
   Three things need to change on the way:
   - **Matching** moves from `SemiSpace.findLeaseForTemplate` to the storage, so a database can use an index. The rule
     is unchanged: all entries in the template map must be in the search map. Building that map stays in main.
   - **Take** is currently a find followed by a remove, with a retry. It becomes one atomic operation.
   - **Renew** currently changes the `Holder` object directly with `setLiveUntil`, which a database would never see.
     It becomes `renew(id, lease)`.
4. Move the implementation to `semispace-storage-memory`, package `org.semispace.storage.memory`.
5. Inject it with a builder, and use `ServiceLoader` as in A:
   `SemiSpace.builder().serializer(..).storage(..).build()`.
6. Decide what to do with public methods that expose storage details: `writeToElements`, `readHolderById`,
   `findOrWaitLeaseForTemplate` and `findAllHolderIds`. They were made for modules that no longer exist.

**Done when:** `semispace-main` does not mention `Holder*`, and the in-memory storage passes the contract tests.

---

## C. Events and waiting

Can be done in the current code, before any module is split out. It is the most important preparation for push.

**Today**, two problems:

- **Waiting is tied to the in-memory storage.** A waiting `read` or `take` is woken by each element added of the same
  type, through `HolderContainer.waitHolder`. A database has no such method, and would need its own way of waiting.
  (Earlier, the wait was skipped if a non-matching element was present, which gave millions of lookups. This is fixed.)
- **Events pass through the singleton.** `EventDistributor` calls the synchronized `SemiSpace.retrieveSpace()`. Events
  are therefore stuck until initialization has finished, and there can only be one space for each JVM.

Steps:

1. Give each `SemiSpace` its own event distribution, without the call to `retrieveSpace()`.
2. Let blocking `read` and `take` wait for events, in the same way for all storages: register the waiter, look once,
   then look again when an available-event matches the template. Registering *before* looking avoids missing an element
   written in between.
3. Add a slow fallback lookup, such as every few seconds, for events lost with a connection.
4. Remove `waitHolder`.
5. Let events originate from the storage (`StorageEvent`) and not from `SemiSpace` after a write. Until B is done, an
   adapter around `HolderContainer` does this.

**Define and document** what listeners can expect, as this must hold for both storages: order, whether an event can
arrive twice, and that the element may be gone when the event arrives.

**Done when:** waiting works without `waitHolder`, still with only a handful of lookups, and two spaces in one JVM do not see each other's events.

---

## D. Startup and time

**Today:** at startup, `SemiSpaceAdmin` looks for other spaces, elects a master and calculates clock skew, using
messages in the space itself. This takes about 3.5 seconds, also for a single space. A shared database makes most of it
unnecessary.

1. Find out why startup time matters to the tests. An attempt to skip the master time query brought startup down to
   1 second, but made 6 tests fail each time (`HolderContainerTest`, `SemiSpaceTest.testNotificationStatistics`).
   The cause was not found.
2. Separate the thread pool and the periodic harvest from master election and clock skew.
3. Use durations for leases, and let the storage decide what the time is: system clock in memory, database clock in
   PostgreSQL. Clock skew between servers is then no longer relevant.
4. Make election and skew optional, and off by default. Consider removing them, as they were made for Terracotta.

**Done when:** `retrieveSpace()` is close to immediate, and tests do not depend on the delay.

---

## E. Release

When A to D are done.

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
