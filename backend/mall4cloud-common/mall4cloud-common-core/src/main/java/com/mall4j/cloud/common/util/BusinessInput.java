package com.mall4j.cloud.common.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import java.time.Instant;
import java.util.Set;

/** Strict input primitives for the maintained business contracts. */
public final class BusinessInput {
    private BusinessInput() { }
    public static void fields(JsonNode body,Set<String> allowed,String... required) {
        if(body==null || !body.isObject()) throw field("body","必须为JSON对象");
        body.fieldNames().forEachRemaining(name->{if(!allowed.contains(name)) throw field(name,"不支持此字段");});
        for(String name:required) if(!body.has(name)) throw field(name,"字段必填");
    }
    public static long id(String value) {
        try { if(value==null || !value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException();return Long.parseLong(value); }
        catch(Exception ex) { throw field("id","必须为Long范围正整数ID字符串"); }
    }
    public static long id(JsonNode body,String name) { return id(text(body,name,1,19)); }
    public static long number(JsonNode body,String name,long min,long max) {
        JsonNode value=body.path(name);
        if(!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue()<min || value.longValue()>max) throw field(name,"整数超出允许范围");
        return value.longValue();
    }
    public static int version(JsonNode body) { return (int)number(body,"version",1,Integer.MAX_VALUE-1); }
    public static String text(JsonNode body,String name,int min,int max) {
        JsonNode value=body.path(name);
        if(!value.isTextual()) throw field(name,"必须为字符串");
        String text=value.textValue();int length=text.codePointCount(0,text.length());
        if(length<min || length>max || text.chars().anyMatch(c->Character.isISOControl(c))) throw field(name,"字符长度或内容无效");
        return text;
    }
    public static String key(String key) { if(key==null || !key.matches("[A-Za-z0-9_-]{16,128}")) throw field("Idempotency-Key","幂等键无效");return key; }
    public static Instant time(JsonNode body,String name) { try { return Instant.parse(text(body,name,1,35)); } catch(Exception ex) { throw field(name,"须为带时区ISO8601时间"); } }
    public static void page(int page,int size) { if(page<1 || page>500 || size<1 || size>100) throw field("pageNum","分页参数无效"); }
    public static ApiV1Exception field(String name,String message) { return ApiV1Exception.fieldError("VALIDATION_FAILED",name,message); }
}
