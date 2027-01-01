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

import org.semispace.serializer.jackson.JacksonSerializer;
import org.semispace.spi.SemiSpaceSerializer;

/// Serializes the objects in a space with Jackson.
module org.semispace.serializer.jackson {
    requires transitive org.semispace.spi;
    requires tools.jackson.core;
    requires transitive tools.jackson.databind;
    requires static tools.jackson.dataformat.xml;
    requires static org.jspecify;

    exports org.semispace.serializer.jackson;

    provides SemiSpaceSerializer with JacksonSerializer;
}
