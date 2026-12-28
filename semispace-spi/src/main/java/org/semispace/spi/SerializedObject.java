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

import static java.util.Objects.requireNonNull;

/// An object in serialized form. The type is kept apart from the content, so that a storage can treat the content as a
/// document, and a serializer can refuse a type before its class is loaded.
///
/// @param type    Class name of the serialized object
/// @param content The object, in the format given by [SemiSpaceSerializer#mediaType()]
public record SerializedObject(String type, String content) {

    public SerializedObject {
        requireNonNull(type, "type");
        requireNonNull(content, "content");
    }
}
