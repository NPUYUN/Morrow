package com.mall4j.cloud.multishop.util;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import java.io.IOException;
public class StrictStringValueDeserializer extends JsonDeserializer<String> {
    @Override public String deserialize(JsonParser p, DeserializationContext c) throws IOException {
        if (p.currentToken()!=JsonToken.VALUE_STRING) return (String)c.handleUnexpectedToken(String.class,p);
        return p.getText();
    }
}
