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

package org.semispace.internal;

import module java.base;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static java.util.Objects.requireNonNull;

/// How an object is searched for. Describes both the elements, and what a read, take or listener looks for.
///
/// @param group      Class name of the object
/// @param properties Public fields and getters which are not null, with their values as text
public record SpaceKey(String group, Map<String, String> properties) {

    private static final Logger log = LoggerFactory.getLogger(SpaceKey.class);

    /// Thread safe, and does not prevent classes from being unloaded.
    private static final ClassValue<Field[]> PUBLIC_FIELDS = new ClassValue<>() {
        @Override
        protected Field[] computeValue(Class<?> type) {
            return type.getFields();
        }
    };

    public SpaceKey {
        requireNonNull(group, "group");
        properties = Map.copyOf(requireNonNull(properties, "properties"));
    }

    public static SpaceKey of(Object object) {
        var properties = new HashMap<String, String>();
        addFields(object, properties);
        addGetters(object, properties);
        return new SpaceKey(object.getClass().getName(), properties);
    }

    /// @return true if the element is in the same group, and has all the properties with the same values
    public boolean matches(String elementGroup, Map<String, String> elementProperties) {
        return group.equals(elementGroup) && elementProperties.entrySet().containsAll(properties.entrySet());
    }

    private static void addFields(Object object, Map<String, String> properties) {
        for (var field : PUBLIC_FIELDS.get(object.getClass())) {
            try {
                addValue(field.getName(), field.get(object), properties);
            } catch (IllegalAccessException e) {
                log.warn("Could not read {}. It is not searchable.", field, e);
            }
        }
    }

    private static void addGetters(Object object, Map<String, String> properties) {
        var getters = new HashMap<String, Method>();
        Stream.of(object.getClass().getMethods())
            .filter(SpaceKey::isGetter)
            .forEach(method -> getters.put(propertyName(method), method));
        getters.forEach((name, getter) -> {
            try {
                addValue(name, getter.invoke(object), properties);
            } catch (IllegalAccessException | InvocationTargetException e) {
                log.error("Could not call {}. It is not searchable.", getter, e);
            }
        });
    }

    private static boolean isGetter(Method method) {
        var name = method.getName();
        return method.getParameterCount() == 0 && name.startsWith("get") && name.length() > 3 && !name.equals("getClass");
    }

    private static String propertyName(Method getter) {
        var name = getter.getName();
        return name.substring(3, 4).toLowerCase() + name.substring(4);
    }

    private static void addValue(String name, @Nullable Object value, Map<String, String> properties) {
        if (value != null) {
            properties.put(name, "" + value);
        }
    }
}
