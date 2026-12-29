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

import org.example.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import org.semispace.exception.SemiSpaceObjectException;
import org.semispace.exception.SemiSpaceUsageException;
import org.semispace.spi.SerializedObject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JacksonSerializerAllowlistTest {

    private static final Order ORDER = new Order("1", LocalDate.EPOCH, List.of(1L, 2L));

    static List<JacksonSerializer> unconfigured() {
        return List.of(
            JacksonSerializer.jacksonSerializerFactory(true),
            JacksonSerializer.jacksonSerializerFactory(false));
    }

    static List<JacksonSerializer> allowingApplication() {
        return List.of(
            JacksonSerializer.allowing("org.example"),
            JacksonSerializer.allowingXml("org.example"));
    }

    static List<JacksonSerializer> allowingSomethingElse() {
        return List.of(
            JacksonSerializer.allowing("org.exam"),
            JacksonSerializer.allowingXml("org.exam"));
    }

    @ParameterizedTest
    @MethodSource("unconfigured")
    void semiSpacePayloadIsAllowedByDefault(JacksonSerializer serializer) {
        var payload = new SerializedObject("a", "b");

        assertEquals(payload, payloadThrough(serializer, payload));
    }

    @ParameterizedTest
    @MethodSource("unconfigured")
    void applicationPayloadIsRefusedByDefault(JacksonSerializer serializer) {
        assertRefused(() -> payloadThrough(serializer, ORDER));
    }

    @ParameterizedTest
    @MethodSource("unconfigured")
    void applicationClassCanBeStoredByDefault(JacksonSerializer serializer) {
        assertEquals(ORDER, serializer.deserialize(serializer.serialize(ORDER), Order.class));
    }

    @ParameterizedTest
    @MethodSource("allowingApplication")
    void applicationClassIsAccepted_whenPackageIsAllowed(JacksonSerializer serializer) {
        assertEquals(ORDER, payloadThrough(serializer, ORDER));
        assertEquals(ORDER, serializer.deserialize(serializer.serialize(ORDER), Order.class));
    }

    @ParameterizedTest
    @MethodSource("allowingSomethingElse")
    void applicationClassIsRefused_whenOnlyOtherPackagesAreAllowed(JacksonSerializer serializer) {
        assertRefused(() -> payloadThrough(serializer, ORDER));
        assertRefused(() -> serializer.deserialize(serializer.serialize(ORDER), Order.class));
    }

    @Test
    void dangerousJdkTypeIsRefused() {
        var forged = new SerializedObject(Envelope.class.getName(), """
            {"payload":["java.lang.ProcessBuilder",{}]}
            """);

        var refusal = assertThrows(SemiSpaceObjectException.class,
            () -> JacksonSerializer.jacksonSerializerFactory(true).deserialize(forged, Envelope.class));

        assertTrue(refusal.getMessage().contains("java.lang.ProcessBuilder"), refusal::getMessage);
    }

    @Test
    void packageNamesAreRequired() {
        assertThrows(SemiSpaceUsageException.class, JacksonSerializer::allowing);
        assertThrows(SemiSpaceUsageException.class, () -> JacksonSerializer.allowing(" "));
    }

    private static Object payloadThrough(JacksonSerializer serializer, Object payload) {
        return serializer.deserialize(serializer.serialize(new Envelope(payload)), Envelope.class).payload();
    }

    private static void assertRefused(Supplier<Object> read) {
        var refusal = assertThrows(SemiSpaceObjectException.class, read::get);
        assertTrue(refusal.getMessage().contains(Order.class.getName()), refusal::getMessage);
    }
}
