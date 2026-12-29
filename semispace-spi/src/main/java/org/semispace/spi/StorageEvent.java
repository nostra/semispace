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

import static java.util.Objects.requireNonNull;

/// Something that happened to an entry. The search map is included, as listeners must be matched also after the entry
/// is gone.
///
/// @param kind      What happened
/// @param id        Id of the entry
/// @param group     Group of the entry
/// @param searchMap Properties of the entry
/// @param liveUntil When the lease of the entry ends, or would have ended
public record StorageEvent(
    Kind kind,
    long id,
    String group,
    Map<String, String> searchMap,
    Instant liveUntil
) {

    public enum Kind {
        AVAILABLE,
        TAKEN,
        /// The lease ended, or was cancelled.
        EXPIRED,
        RENEWED
    }

    public StorageEvent {
        requireNonNull(kind, "kind");
        requireNonNull(group, "group");
        requireNonNull(liveUntil, "liveUntil");
        searchMap = Map.copyOf(requireNonNull(searchMap, "searchMap"));
    }

    public static StorageEvent of(Kind kind, StoredEntry entry) {
        requireNonNull(entry, "entry");
        return new StorageEvent(kind, entry.id(), entry.group(), entry.searchMap(), entry.liveUntil());
    }
}
