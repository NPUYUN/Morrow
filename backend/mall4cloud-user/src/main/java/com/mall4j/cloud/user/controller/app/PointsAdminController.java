package com.mall4j.cloud.user.controller.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.user.service.PointsLedgerService;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/** Platform-only points correction; gateway resource must enforce points:adjust. */
@RestController
@RequestMapping("/p/points")
public class PointsAdminController {
    private final PointsLedgerService points;
    public PointsAdminController(PointsLedgerService points) { this.points=points; }

    @PostMapping("/adjustments")
    public ServerResponseEntity<Map<String,Object>> adjust(@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body) {
        var identity=AuthUserContext.get();
        if(identity==null || identity.getUserId()==null) throw ApiV1Exception.rejected("A00004");
        if(!Integer.valueOf(2).equals(identity.getSysType())) throw ApiV1Exception.rejected("FORBIDDEN");
        if(body==null || !body.isObject()) throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","必须为JSON对象");
        Set<String> allowed=Set.of("userId","delta","reason","expiresAt","version");
        body.fieldNames().forEachRemaining(name->{if(!allowed.contains(name))throw ApiV1Exception.fieldError("VALIDATION_FAILED",name,"不支持此字段");});
        for(String name:allowed) if(!body.has(name)) throw ApiV1Exception.fieldError("VALIDATION_FAILED",name,"字段必填");
        long userId=id(text(body,"userId"),"userId");
        JsonNode deltaNode=body.get("delta");
        if(!deltaNode.isIntegralNumber()||!deltaNode.canConvertToLong()) throw ApiV1Exception.fieldError("VALIDATION_FAILED","delta","必须为整数");
        String reason=text(body,"reason");
        JsonNode versionNode=body.get("version");
        if(!versionNode.isIntegralNumber()||!versionNode.canConvertToLong()||versionNode.longValue()<1||versionNode.longValue()>Integer.MAX_VALUE)
            throw ApiV1Exception.fieldError("VALIDATION_FAILED","version","版本无效");
        Instant expires=null; JsonNode expiry=body.get("expiresAt");
        if(!expiry.isNull()) {
            if(!expiry.isTextual()) throw ApiV1Exception.fieldError("VALIDATION_FAILED","expiresAt","必须为UTC ISO8601时间或null");
            try { expires=Instant.parse(expiry.textValue()); } catch(RuntimeException e) { throw ApiV1Exception.fieldError("VALIDATION_FAILED","expiresAt","必须为UTC ISO8601时间或null"); }
        }
        return ServerResponseEntity.success(points.adjust(identity.getUserId(),userId,deltaNode.longValue(),reason,key,expires,versionNode.longValue()));
    }
    private static String text(JsonNode body,String key) { JsonNode v=body.get(key); if(v==null||!v.isTextual()) throw ApiV1Exception.fieldError("VALIDATION_FAILED",key,"必须为字符串"); return v.textValue(); }
    private static long id(String raw,String field) { try { if(raw==null||!raw.matches("[1-9][0-9]{0,18}")) throw new NumberFormatException(); return Long.parseLong(raw); } catch(RuntimeException e) { throw ApiV1Exception.fieldError("VALIDATION_FAILED",field,"必须为Long范围内正十进制字符串"); } }
}
