package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

/** Keeps identifiers as JSON strings; Jackson's normal scalar coercion would accept JSON numbers. */
public final class StrictStringValueDeserializer extends JsonDeserializer<String> {
    @Override
    public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() != JsonToken.VALUE_STRING) {
            parser.skipChildren();
            // A sentinel survives binding so checkout validation can return the v1 422 field error.
            return "\u0000";
        }
        return parser.getText();
    }
}
