package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Binds string maps without accepting numeric or object-to-string coercion. */
public final class StrictStringMapDeserializer extends JsonDeserializer<Map<String, String>> {
    @Override
    public Map<String, String> deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        if (parser.currentToken() != JsonToken.START_OBJECT) {
            parser.skipChildren();
            values.put("\u0000", "\u0000");
            return values;
        }
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            String name = parser.currentName();
            JsonToken valueToken = parser.nextToken();
            if (valueToken == JsonToken.VALUE_STRING) values.put(name, parser.getText());
            else {
                parser.skipChildren();
                values.put(name, "\u0000");
            }
        }
        return values;
    }
}
