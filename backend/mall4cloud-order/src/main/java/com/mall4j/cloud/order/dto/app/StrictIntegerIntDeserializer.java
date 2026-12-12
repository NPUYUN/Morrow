package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;

import java.io.IOException;

/** Rejects decimal and string coercion for integer version fields. */
public final class StrictIntegerIntDeserializer extends JsonDeserializer<Integer> {
    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            throw JsonMappingException.from(parser, "value must be an integer JSON number");
        }
        try {
            return parser.getIntValue();
        } catch (RuntimeException ex) {
            throw JsonMappingException.from(parser, "value is outside the supported integer range", ex);
        }
    }
}
