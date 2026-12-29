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

/// An entry as it was when it was read from the storage. It does not change if the entry is renewed later.
///
/// @param id        Unique in the storage, and never reused
/// @param group     Entries are only found by searches in the same group
/// @param searchMap Properties which a template is compared with
/// @param content   The object itself
/// @param liveUntil When the lease ends, according to the clock of the storage
public record StoredEntry(
    long id,
    String group,
    Map<String, String> searchMap,
    SerializedObject content,
    Instant liveUntil
) {

    public StoredEntry {
        requireNonNull(group, "group");
        requireNonNull(content, "content");
        requireNonNull(liveUntil, "liveUntil");
        searchMap = Map.copyOf(requireNonNull(searchMap, "searchMap"));
    }
}
