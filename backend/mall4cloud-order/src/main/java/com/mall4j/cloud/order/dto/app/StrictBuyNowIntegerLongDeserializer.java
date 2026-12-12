package com.mall4j.cloud.order.dto.app;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

/** Defers wrong JSON number types to checkout validation so they map to v1 VALIDATION_FAILED/422. */
public final class StrictBuyNowIntegerLongDeserializer extends JsonDeserializer<Long> {
    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            parser.skipChildren();
            return Long.MIN_VALUE;
        }
        try {
            return parser.getLongValue();
        } catch (IOException exception) {
            return Long.MIN_VALUE;
        }
    }
}
