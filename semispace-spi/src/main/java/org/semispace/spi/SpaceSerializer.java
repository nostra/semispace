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

/// Converts between objects and the form they have in a [SpaceStorage]. Implementations must be thread safe.
public interface SpaceSerializer {

    /// @throws org.semispace.exception.SemiSpaceObjectException If the object cannot be serialized
    SerializedObject serialize(Object object);

    /// The data names the class to create, which must be the expected class or a subtype of it. This must be checked
    /// before the object is created. An implementation which limits the permitted types must check
    /// [SerializedObject#type()] before the class is loaded.
    ///
    /// The class should be loaded with the class loader of the expected class, as the serializer may be in a module
    /// which does not know the classes of the application.
    ///
    /// @param expected Class of the result, or a supertype. Use `Object.class` if nothing is known about it.
    /// @throws org.semispace.exception.SemiSpaceObjectException If the type is unknown, refused or not of the expected
    ///                                                          class, or if the content is invalid
    <T> T deserialize(SerializedObject serialized, Class<T> expected);

    /// Lets a storage refuse a serializer with a format it does not support.
    ///
    /// @return Format of the content, such as `application/json`
    String mediaType();
}
