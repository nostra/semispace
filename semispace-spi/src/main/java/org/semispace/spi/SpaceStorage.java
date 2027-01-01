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

package org.semispace.spi;

import module java.base;

/// Keeps the entries of a space. Implementations must be thread safe, and may be shared by several spaces.
///
/// The storage decides what the time is. An entry is expired when its lease has ended, and must then not be returned or
/// renewed, whether it has been removed or not. A lease which is too long to be represented lasts as long as possible. The
/// end of a lease can always be converted with [Instant#toEpochMilli()].
///
/// A template matches an entry in the same group when all properties of the template are in the search map of the entry,
/// with equal values. Any of the matching entries may be returned.
///
/// No method waits for an entry to appear. That is done by the space, by means of the events.
public interface SpaceStorage extends AutoCloseable {

    /// A space refuses to start with a serializer which has a format the storage does not support.
    ///
    /// @param mediaType See [SemiSpaceSerializer#mediaType()]
    default boolean supports(String mediaType) {
        return true;
    }

    /// Each space which uses the storage calls this once, before any other method.
    ///
    /// An event must never be sent twice to the same space, but may be lost, such as when a connection is broken. The
    /// order does not matter.
    ///
    /// @param events Receives what happens to all entries, also when caused by another space with the same storage. It
    ///               may be called from any thread, and must be quick and not throw exceptions.
    void subscribe(Consumer<StorageEvent> events);

    /// The event [StorageEvent.Kind#AVAILABLE] must not be sent before the entry can be found.
    ///
    /// @param group     Entries are only found by searches in the same group
    /// @param searchMap Properties which a template is compared with
    /// @param content   The object itself. The storage may return it in a canonical format with the same meaning.
    /// @param lease     Duration from now
    /// @return The entry as it was stored, with the id it was given
    StoredEntry insert(String group, Map<String, String> searchMap, SerializedObject content, Duration lease);

    Optional<StoredEntry> find(String group, Map<String, String> template);

    /// Find and remove an entry as one atomic operation. An entry is never given to more than one caller.
    Optional<StoredEntry> take(String group, Map<String, String> template);

    Optional<StoredEntry> findById(long id);

    /// Remove an entry before its lease has ended.
    ///
    /// @return false if the entry did not exist
    boolean cancel(long id);

    /// @param lease Duration from now, which replaces the remaining lease
    /// @return false if the entry did not exist, or was expired
    boolean renew(long id, Duration lease);

    /// Remove all expired entries. Each results in one event, also if several spaces do this at the same time.
    ///
    /// @return Number of entries removed by this call
    int removeExpired();

    /// @return Number of entries, which may include expired entries not yet removed
    long size();

    @Override
    void close();
}
