package com.mall4j.cloud.rbac.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import java.io.IOException;

/** A menu enum, sequence or version is an integer token, never a coerced decimal or string. */
public final class StrictMenuIntegerDeserializer extends JsonDeserializer<Integer> {
    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT)
            throw JsonMappingException.from(parser, "菜单状态、排序及版本必须为JSON整数");
        try { return parser.getIntValue(); }
        catch (IOException | RuntimeException invalid) {
            throw JsonMappingException.from(parser, "菜单整数字段超出32位整数范围", invalid);
        }
    }
}
