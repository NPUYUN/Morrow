package com.mall4j.cloud.platform.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import java.io.IOException;

/** Public setting CAS versions do not accept decimal or string coercion. */
public final class StrictSettingVersionDeserializer extends JsonDeserializer<Integer> {
    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT)
            throw JsonMappingException.from(parser, "配置版本必须为JSON整数");
        try { return parser.getIntValue(); }
        catch (IOException | RuntimeException invalid) {
            throw JsonMappingException.from(parser, "配置版本超出32位整数范围", invalid);
        }
    }
}
