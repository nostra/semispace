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

package org.semispace;

import org.semispace.exception.SemiSpaceObjectException;
import org.semispace.exception.SemiSpaceUsageException;
import tools.jackson.core.JacksonException;
import static tools.jackson.core.StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION;
import tools.jackson.databind.DefaultTyping;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.exc.InvalidTypeIdException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.xml.XmlMapper;

public class JacksonSerializer implements SemiSpaceSerializer {
    private final ObjectMapper mapper;

    /**
     * Null when the mapper is supplied from the outside, in which case the supplier decides what to allow.
     */
    private final TypeAllowlist allowlist;

    /**
     * Payloads of actor messages, and other values in fields declared as Object, are limited to SemiSpace
     * types. Use {@link #allowing(String...)} in order to send payload classes of your own.
     */
    public static JacksonSerializer jacksonSerializerFactory(boolean json) {
        return json ? createJson(new TypeAllowlist()) : createXml(new TypeAllowlist());
    }

    /**
     * JSON serializer which accepts classes in the given packages and their sub packages, in addition to SemiSpace
     * types. All other classes are refused when read, also as elements stored in the space.
     *
     * @param packageNames At least one package, such as "org.example"
     */
    public static JacksonSerializer allowing(String... packageNames) {
        return createJson(configuredAllowlist(packageNames));
    }

    /**
     * XML variant of {@link #allowing(String...)}. Needs the optional jackson-dataformat-xml dependency.
     */
    public static JacksonSerializer allowingXml(String... packageNames) {
        return createXml(configuredAllowlist(packageNames));
    }

    private static TypeAllowlist configuredAllowlist(String... packageNames) {
        if (packageNames.length == 0) {
            throw new SemiSpaceUsageException("Need at least one package to allow");
        }
        return new TypeAllowlist(packageNames);
    }

    private static JacksonSerializer createJson(TypeAllowlist allowlist) {
        return new JacksonSerializer(JsonMapper.builder()
                .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
                .enable(INCLUDE_SOURCE_IN_LOCATION)
                .activateDefaultTyping(allowlist, DefaultTyping.JAVA_LANG_OBJECT)
                .build(), allowlist);
    }

    private static JacksonSerializer createXml(TypeAllowlist allowlist) {
        return new JacksonSerializer(XmlMapperFactory.create(allowlist), allowlist);
    }

    /**
     * Isolates all references to the optional jackson-dataformat-xml dependency. Keeping them in a
     * separate class means the bytecode verifier of JacksonSerializer never needs to load XmlMapper,
     * so JSON serialization works when jackson-dataformat-xml is absent from the classpath.
     */
    private static final class XmlMapperFactory {
        static ObjectMapper create(TypeAllowlist allowlist) {
            return XmlMapper.builder()
                    .disable(SerializationFeature.FAIL_ON_EMPTY_BEANS)
                    .enable(INCLUDE_SOURCE_IN_LOCATION)
                    .activateDefaultTyping(allowlist, DefaultTyping.JAVA_LANG_OBJECT)
                    .build();
        }
    }

    public JacksonSerializer(ObjectMapper mapper) {
        this(mapper, null);
    }

    private JacksonSerializer(ObjectMapper mapper, TypeAllowlist allowlist) {
        this.mapper = mapper;
        this.allowlist = allowlist;
    }

    @Override
    public String objectToXml(Object obj) {
        if ( obj == null ) {
            return null;
        }
        try {
            JacksonObject holder = new JacksonObject();
            holder.className = obj.getClass().getName();
            holder.payload = mapper.writeValueAsString(obj);
            return mapper.writeValueAsString(holder);
        } catch (JacksonException e) {
            throw new SemiSpaceObjectException("Could not process json", e);
        }
    }

    @Override
    public Object xmlToObject(String xml) {
        if (xml == null || xml.isEmpty()) {
            return null;
        }

        try {
            JacksonObject holder = mapper.readValue( xml, JacksonObject.class);
            if (allowlist != null && !allowlist.permitsStoredType(holder.className)) {
                throw new SemiSpaceObjectException(refusalOf(holder.className));
            }
            Class<?> type = Class.forName(holder.className);
            return mapper.readValue(holder.payload, type);
        } catch (InvalidTypeIdException e) {
            throw new SemiSpaceObjectException(refusalOf(e.getTypeId()), e);
        } catch (JacksonException e) {
            throw new SemiSpaceObjectException("Jackson could not process json", e);
        } catch (ClassNotFoundException e) {
            throw new SemiSpaceObjectException("Class not found, which implies that objects in backend storage are " +
                    "broken, or that distribution uses different versions of application", e);
        }
    }

    private static String refusalOf(String className) {
        return "Class " + className + " is unknown or not allowed. If it is yours, allow its package with "
                + "SemiSpace.retrieveSpace(JacksonSerializer.allowing(\"your.package\"))";
    }

    private static class JacksonObject {
        public String className;
        public String payload;
    }
}
