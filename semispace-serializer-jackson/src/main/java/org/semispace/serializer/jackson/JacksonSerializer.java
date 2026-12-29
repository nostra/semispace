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

package org.semispace.serializer.jackson;

import module java.base;
import org.semispace.exception.SemiSpaceObjectException;
import org.semispace.exception.SemiSpaceUsageException;
import org.semispace.spi.SemiSpaceSerializer;
import org.semispace.spi.SerializedObject;
import tools.jackson.core.JacksonException;
import static tools.jackson.core.StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION;
import tools.jackson.databind.DefaultTyping;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.cfg.MapperBuilder;
import tools.jackson.databind.exc.InvalidTypeIdException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.xml.XmlMapper;

import static java.util.Objects.requireNonNull;

/// Serializes to JSON, or to XML if the optional jackson-dataformat-xml dependency is present.
public class JacksonSerializer implements SemiSpaceSerializer {

    private final ObjectMapper mapper;
    private final Predicate<String> permitted;

    /// Used when the serializer is found by [ServiceLoader]. Same as `jacksonSerializerFactory(true)`.
    public JacksonSerializer() {
        this(new TypeAllowlist());
    }

    /// The supplier of the mapper decides what to allow.
    public JacksonSerializer(ObjectMapper mapper) {
        this(mapper, _ -> true);
    }

    private JacksonSerializer(TypeAllowlist allowlist) {
        this(configure(JsonMapper.builder(), allowlist), allowlist::permitsStoredType);
    }

    private JacksonSerializer(ObjectMapper mapper, Predicate<String> permitted) {
        this.mapper = requireNonNull(mapper, "mapper");
        this.permitted = permitted;
    }

    /// Payloads of actor messages, and other values in fields declared as Object, are limited to SemiSpace
    /// types. Use [allowing][#allowing(String...)] in order to send payload classes of your own.
    public static JacksonSerializer jacksonSerializerFactory(boolean json) {
        return json ? new JacksonSerializer() : createXml(new TypeAllowlist());
    }

    /// JSON serializer which accepts classes in the given packages and their sub packages, in addition to SemiSpace
    /// types. All other classes are refused when read, also as elements stored in the space.
    ///
    /// @param packageNames At least one package, such as "org.example"
    public static JacksonSerializer allowing(String... packageNames) {
        return new JacksonSerializer(configuredAllowlist(packageNames));
    }

    /// XML variant of [allowing][#allowing(String...)]. Needs the optional jackson-dataformat-xml dependency.
    public static JacksonSerializer allowingXml(String... packageNames) {
        return createXml(configuredAllowlist(packageNames));
    }

    private static String refusalOf(String className) {
        return "Class " + className + " is unknown or not allowed. If it is yours, allow its package with "
                + "SemiSpace.retrieveSpace(JacksonSerializer.allowing(\"your.package\"))";
    }

    private static TypeAllowlist configuredAllowlist(String... packageNames) {
        if (packageNames.length == 0) {
            throw new SemiSpaceUsageException("Need at least one package to allow");
        }
        return new TypeAllowlist(packageNames);
    }

    private static JacksonSerializer createXml(TypeAllowlist allowlist) {
        return new JacksonSerializer(XmlMapperFactory.create(allowlist), allowlist::permitsStoredType);
    }

    private static ObjectMapper configure(MapperBuilder<?, ?> builder, TypeAllowlist allowlist) {
        return builder
                .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
                .enable(INCLUDE_SOURCE_IN_LOCATION)
                .activateDefaultTyping(allowlist, DefaultTyping.JAVA_LANG_OBJECT)
                .build();
    }

    @Override
    public SerializedObject serialize(Object object) {
        try {
            return new SerializedObject(object.getClass().getName(), mapper.writeValueAsString(object));
        } catch (JacksonException e) {
            throw new SemiSpaceObjectException("Jackson could not serialize " + object.getClass().getName(), e);
        }
    }

    @Override
    public <T> T deserialize(SerializedObject serialized, Class<T> expected) {
        var type = serialized.type();
        if (!permitted.test(type)) {
            throw new SemiSpaceObjectException(refusalOf(type), null);
        }
        try {
            var stored = Class.forName(type, false, expected.getClassLoader()).asSubclass(expected);
            return mapper.readValue(serialized.content(), stored);
        } catch (ClassNotFoundException | ClassCastException e) {
            throw new SemiSpaceObjectException("Stored class " + type + " is not a known " + expected.getName(), e);
        } catch (InvalidTypeIdException e) {
            throw new SemiSpaceObjectException(refusalOf(e.getTypeId()), e);
        } catch (JacksonException e) {
            throw new SemiSpaceObjectException("Jackson could not deserialize " + type, e);
        }
    }

    @Override
    public String mediaType() {
        return "application/" + mapper.tokenStreamFactory().getFormatName().toLowerCase(Locale.ROOT);
    }

    /// Isolates all references to the optional jackson-dataformat-xml dependency. Keeping them in a
    /// separate class means the bytecode verifier of JacksonSerializer never needs to load XmlMapper,
    /// so JSON serialization works when jackson-dataformat-xml is absent from the classpath.
    private static final class XmlMapperFactory {
        static ObjectMapper create(TypeAllowlist allowlist) {
            return configure(XmlMapper.builder(), allowlist);
        }
    }
}
