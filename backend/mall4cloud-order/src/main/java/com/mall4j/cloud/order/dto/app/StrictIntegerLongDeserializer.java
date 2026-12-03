package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;

import java.io.IOException;

/** Rejects decimal and string coercion for integral checkout fields. */
public final class StrictIntegerLongDeserializer extends JsonDeserializer<Long> {
    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            throw JsonMappingException.from(parser, "points must be an integer JSON number");
        }
        try {
            return parser.getLongValue();
        } catch (RuntimeException ex) {
            throw JsonMappingException.from(parser, "points is outside the supported integer range", ex);
        }
    }
}
