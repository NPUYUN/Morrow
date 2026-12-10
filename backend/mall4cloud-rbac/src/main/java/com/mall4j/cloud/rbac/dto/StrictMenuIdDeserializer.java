package com.mall4j.cloud.rbac.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import java.io.IOException;

/** IDs accept decimal digit strings without losing precision; numeric fractions are rejected. */
public final class StrictMenuIdDeserializer extends JsonDeserializer<Long> {
    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() == JsonToken.VALUE_NUMBER_INT) {
            try { return parser.getLongValue(); }
            catch (IOException | RuntimeException invalid) {
                throw JsonMappingException.from(parser, "菜单编号超出64位整数范围", invalid);
            }
        }
        if (parser.currentToken() == JsonToken.VALUE_STRING) {
            String value = parser.getText();
            if (value.matches("0|[1-9][0-9]{0,18}")) {
                try { return Long.parseLong(value); }
                catch (NumberFormatException invalid) {
                    throw JsonMappingException.from(parser, "菜单编号超出64位整数范围", invalid);
                }
            }
        }
        throw JsonMappingException.from(parser, "菜单编号必须为整数或十进制数字字符串");
    }
}
