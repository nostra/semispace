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

import org.example.Order;
import org.junit.jupiter.api.Test;

import org.semispace.exception.SemiSpaceObjectException;
import org.semispace.spi.SerializedObject;
import org.semispace.spi.SemiSpaceSerializer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JacksonSerializerTest {

    interface Message {
    }

    record Greeting(String text) implements Message {
    }

    private static final Order ORDER = new Order("1", LocalDate.EPOCH, List.of(1L, 2L));

    private final JacksonSerializer serializer = new JacksonSerializer();

    @Test
    void contentIsPlainJson() {
        assertEquals(
            new SerializedObject("org.example.Order", """
                {"id":"1","placed":"1970-01-01","quantities":[1,2]}"""),
            serializer.serialize(ORDER));
    }

    @Test
    void supertypeCanBeExpected() {
        var greeting = new Greeting("hello");

        assertEquals(greeting, serializer.deserialize(serializer.serialize(greeting), Message.class));
    }

    @Test
    void otherTypeThanExpectedIsRefused() {
        var serialized = serializer.serialize(ORDER);

        var refusal = assertThrows(SemiSpaceObjectException.class,
            () -> serializer.deserialize(serialized, Envelope.class));

        assertTrue(refusal.getMessage().contains(Order.class.getName()), refusal::getMessage);
        assertTrue(refusal.getMessage().contains(Envelope.class.getName()), refusal::getMessage);
    }

    @Test
    void unknownClassIsRefused() {
        var unknown = new SerializedObject("org.example.Unknown", "{}");

        assertThrows(SemiSpaceObjectException.class, () -> serializer.deserialize(unknown, Order.class));
    }

    @Test
    void mediaTypeFollowsMapper() {
        assertEquals("application/json", JacksonSerializer.allowing("org.example").mediaType());
        assertEquals("application/xml", JacksonSerializer.allowingXml("org.example").mediaType());
    }

    @Test
    void serializerIsFoundAsService() {
        // Usually declared in the module-info of semispace-main
        getClass().getModule().addUses(SemiSpaceSerializer.class);

        var found = ServiceLoader.load(SemiSpaceSerializer.class).stream().map(ServiceLoader.Provider::get).toList();

        assertEquals(1, found.size());
        assertInstanceOf(JacksonSerializer.class, found.getFirst());
    }
}
