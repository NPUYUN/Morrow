package com.mall4j.cloud.product.util;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import java.io.IOException;

public class StrictLongIntegerDeserializer extends JsonDeserializer<Long> {
    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) throw JsonMappingException.from(parser, "金额必须为JSON整数分");
        try { return parser.getLongValue(); }
        catch (IOException | RuntimeException exception) { throw JsonMappingException.from(parser, "金额超出整数范围"); }
    }
}
