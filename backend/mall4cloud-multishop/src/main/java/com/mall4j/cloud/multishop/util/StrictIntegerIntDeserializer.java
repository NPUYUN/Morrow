package com.mall4j.cloud.multishop.util;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import java.io.IOException;
public class StrictIntegerIntDeserializer extends JsonDeserializer<Integer> {
    @Override public Integer deserialize(JsonParser p, DeserializationContext c) throws IOException {
        if (p.currentToken()!=JsonToken.VALUE_NUMBER_INT) return (Integer)c.handleUnexpectedToken(Integer.class,p);
        return p.getIntValue();
    }
}
