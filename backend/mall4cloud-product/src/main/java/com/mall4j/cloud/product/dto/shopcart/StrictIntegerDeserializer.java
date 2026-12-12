package com.mall4j.cloud.product.dto.shopcart;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;

import java.io.IOException;

/** Rejects decimal and string coercion for the signed quantity delta in API-09. */
public class StrictIntegerDeserializer extends StdDeserializer<Integer> {

    public StrictIntegerDeserializer() {
        super(Integer.class);
    }

    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            throw JsonMappingException.from(parser, "count必须为整数");
        }
        try {
            return parser.getIntValue();
        } catch (IOException | RuntimeException exception) {
            throw JsonMappingException.from(parser, "count超出整数范围");
        }
    }
}
