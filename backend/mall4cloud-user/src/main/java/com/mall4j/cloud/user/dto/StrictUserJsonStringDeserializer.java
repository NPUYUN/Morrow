package com.mall4j.cloud.user.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;

import java.io.IOException;

public final class StrictUserJsonStringDeserializer extends JsonDeserializer<String> {
    public static final String INVALID_JSON_STRING_TYPE = "#".repeat(4097);

    @Override public String deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (!parser.hasToken(com.fasterxml.jackson.core.JsonToken.VALUE_STRING)) return INVALID_JSON_STRING_TYPE;
        return parser.getText();
    }
}
