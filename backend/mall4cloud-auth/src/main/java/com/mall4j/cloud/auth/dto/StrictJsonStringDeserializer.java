package com.mall4j.cloud.auth.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

/** Prevents Jackson's default number/boolean-to-String coercion on frozen JSON string fields. */
public final class StrictJsonStringDeserializer extends JsonDeserializer<String> {
    /** Longer than every public auth string bound, so endpoint validation returns v1 422. */
    public static final String INVALID_JSON_STRING_TYPE = "#".repeat(4097);

    @Override
    public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (!parser.hasToken(com.fasterxml.jackson.core.JsonToken.VALUE_STRING)) return INVALID_JSON_STRING_TYPE;
        return parser.getText();
    }
}
