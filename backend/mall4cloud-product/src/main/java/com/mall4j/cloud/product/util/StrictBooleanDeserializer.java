package com.mall4j.cloud.product.util;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

/** Accepts only JSON true/false tokens for v1 boolean fields. */
public class StrictBooleanDeserializer extends JsonDeserializer<Boolean> {
    @Override
    public Boolean deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() == JsonToken.VALUE_TRUE) return Boolean.TRUE;
        if (parser.currentToken() == JsonToken.VALUE_FALSE) return Boolean.FALSE;
        return (Boolean) context.handleUnexpectedToken(Boolean.class, parser);
    }
}
