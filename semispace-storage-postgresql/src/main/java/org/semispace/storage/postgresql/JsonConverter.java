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

package org.semispace.storage.postgresql;

import module java.base;
import org.semispace.spi.StorageEvent;
import org.semispace.spi.StorageEvent.Kind;
import static tools.jackson.core.StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN;
import tools.jackson.core.type.TypeReference;
import static tools.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES;
import static tools.jackson.databind.cfg.JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS;
import static tools.jackson.databind.cfg.JsonNodeFeature.WRITE_PROPERTIES_SORTED;
import tools.jackson.databind.json.JsonMapper;

/// Content, search maps and events, as they are represented in the database.
final class JsonConverter {

    /// Decimal numbers are kept exactly as they are.
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(WRITE_PROPERTIES_SORTED, USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .enable(WRITE_BIGDECIMAL_AS_PLAIN)
            .build();

    private static final TypeReference<Map<String, String>> SEARCH_MAP = new TypeReference<>() {
    };

    private JsonConverter() {
    }

    /// JSONB has whitespace and an order of properties of its own. The canonical format has sorted properties, no
    /// whitespace, and no exponents in numbers.
    static String canonical(String json) {
        return MAPPER.writeValueAsString(MAPPER.readTree(json));
    }

    static String write(Map<String, String> searchMap) {
        return MAPPER.writeValueAsString(searchMap);
    }

    static Map<String, String> readMap(String json) {
        return MAPPER.readValue(json, SEARCH_MAP);
    }

    static StorageEvent readEvent(String json) {
        var event = MAPPER.readTree(json);
        return new StorageEvent(
                Kind.valueOf(event.required("kind").asString()),
                event.required("id").asLong(),
                event.required("group").asString(),
                MAPPER.convertValue(event.required("search"), SEARCH_MAP),
                instantOf(event.required("liveUntilMicros").asLong())
        );
    }

    /// PostgreSQL has microsecond precision.
    static Instant instantOf(long micros) {
        return Instant.EPOCH.plus(micros, ChronoUnit.MICROS);
    }
}
