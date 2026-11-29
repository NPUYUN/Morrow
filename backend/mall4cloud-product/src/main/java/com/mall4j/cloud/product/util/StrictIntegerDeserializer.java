package com.mall4j.cloud.product.util;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

/** Accepts only an in-range JSON integer token; decimal coercion and strings are rejected. */
public class StrictIntegerDeserializer extends JsonDeserializer<Integer> {
    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            return (Integer) context.handleUnexpectedToken(Integer.class, parser);
        }
        try {
            return parser.getIntValue();
        } catch (IOException | ArithmeticException exception) {
            return (Integer) context.handleWeirdNumberValue(Integer.class, parser.getNumberValue(), "32-bit integer required");
        }
    }
}
