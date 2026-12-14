package com.mall4j.cloud.product.util;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import java.io.IOException;

/** Catalog IDs keep legacy integer-token compatibility while preserving decimal string IDs. */
public class StrictCatalogIdDeserializer extends JsonDeserializer<Long> {
    @Override public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() == JsonToken.VALUE_STRING) {
            String value = parser.getText();
            if (!value.matches("0|[1-9][0-9]{0,18}")) throw JsonMappingException.from(parser, "编号必须为整数字符串");
            try { return Long.parseLong(value); }
            catch (NumberFormatException exception) { throw JsonMappingException.from(parser, "编号超出范围"); }
        }
        if (parser.currentToken() == JsonToken.VALUE_NUMBER_INT) {
            try { return parser.getLongValue(); }
            catch (IOException | RuntimeException exception) { throw JsonMappingException.from(parser, "编号超出范围"); }
        }
        throw JsonMappingException.from(parser, "编号必须为整数或整数字符串，不能使用小数");
    }
}
