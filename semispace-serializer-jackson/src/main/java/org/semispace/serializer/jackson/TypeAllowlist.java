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
 *
 * Description:  See javadoc below
 */

package org.semispace.serializer.jackson;

import module java.base;

import org.semispace.exception.SemiSpaceUsageException;
import tools.jackson.databind.DatabindContext;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.jsontype.PolymorphicTypeValidator;

/// The types that serialized data may name. As the data itself says which class to create, accepting any class would
/// let whoever wrote the data create arbitrary objects.
///
/// Types in SemiSpace itself are always allowed.
final class TypeAllowlist extends PolymorphicTypeValidator.Base {

    private static final String SEMISPACE_PACKAGE = "org.semispace.";

    private final List<String> applicationPrefixes;

    TypeAllowlist(String... applicationPackages) {
        this.applicationPrefixes = Arrays.stream(applicationPackages)
            .map(TypeAllowlist::toPrefix)
            .toList();
    }

    /// Without configured packages, there is no way of knowing which classes the application stores in the space.
    boolean permitsStoredType(String className) {
        return applicationPrefixes.isEmpty() || permits(className);
    }

    boolean permits(String className) {
        return className.startsWith(SEMISPACE_PACKAGE) ||
            applicationPrefixes.stream().anyMatch(className::startsWith);
    }

    @Override
    public Validity validateSubClassName(DatabindContext ctxt, JavaType baseType, String subClassName) {
        return permits(subClassName) ? Validity.ALLOWED : Validity.DENIED;
    }

    @Override
    public Validity validateSubType(DatabindContext ctxt, JavaType baseType, JavaType subType) {
        return permits(subType.getRawClass().getName()) ? Validity.ALLOWED : Validity.DENIED;
    }

    /// The trailing dot keeps `org.example` from including `org.examples`.
    private static String toPrefix(String packageName) {
        if (packageName == null || packageName.isBlank() || packageName.startsWith(".")) {
            throw new SemiSpaceUsageException("Not a package name: '" + packageName + "'");
        }
        return packageName.endsWith(".") ? packageName : packageName + ".";
    }
}
