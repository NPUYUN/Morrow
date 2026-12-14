package com.mall4j.cloud.platform.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.multishop.dto.CouponAdminRequest;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import java.util.Set;

/** Platform coupon façade. Coupon records remain owned by multishop; platform identity is checked here. */
@RestController
@RequestMapping("/p/coupons")
public class MarketingCouponAdminController {
    private final CouponFeignClient coupons;
    public MarketingCouponAdminController(CouponFeignClient coupons){this.coupons=coupons;}
    private long actor(){var u=AuthUserContext.get();if(u==null||u.getUserId()==null)throw ApiV1Exception.rejected("A00004");if(!Integer.valueOf(2).equals(u.getSysType()))throw ApiV1Exception.rejected("FORBIDDEN");return u.getUserId();}
    @GetMapping("/page") public ServerResponseEntity<Map<String,Object>> page(@RequestParam(defaultValue="1")int pageNum,@RequestParam(defaultValue="20")int pageSize,@RequestParam(required=false)String keyword,@RequestParam(required=false)String status){return data(coupons.adminPage(new CouponAdminRequest(actor(),null,null,pageNum,pageSize,keyword,status,null,null,null)));}
    @GetMapping public ServerResponseEntity<Map<String,Object>> detail(@RequestParam String couponId){return data(coupons.adminDetail(new CouponAdminRequest(actor(),couponId,null,null,null,null,null,null,null,null)));}
    @PostMapping public ServerResponseEntity<Map<String,Object>> create(@RequestBody JsonNode body){return data(coupons.adminCreate(new CouponAdminRequest(actor(),null,null,null,null,null,null,null,null,body)));}
    @PutMapping public ServerResponseEntity<Map<String,Object>> update(@RequestBody JsonNode body){return data(coupons.adminUpdate(new CouponAdminRequest(actor(),null,null,null,null,null,null,null,null,body)));}
    @DeleteMapping public ServerResponseEntity<Void> delete(@RequestParam String couponId,@RequestParam int version){data(coupons.adminDelete(new CouponAdminRequest(actor(),couponId,version,null,null,null,null,null,null,null)));return ServerResponseEntity.success();}
    @PostMapping("/{id}/publish") public ServerResponseEntity<Map<String,Object>> publish(@PathVariable String id,@RequestHeader("Idempotency-Key")String key,@RequestBody JsonNode body){only(body,Set.of("version"));return data(coupons.adminPublish(new CouponAdminRequest(actor(),id,version(body),null,null,null,null,key,null,null)));}
    @PostMapping("/{id}/disable") public ServerResponseEntity<Map<String,Object>> disable(@PathVariable String id,@RequestHeader("Idempotency-Key")String key,@RequestBody JsonNode body){only(body,Set.of("version","reason"));JsonNode reason=body.get("reason");if(!reason.isTextual()||reason.textValue().isBlank()||reason.textValue().length()>500)throw ApiV1Exception.fieldError("VALIDATION_FAILED","reason","必须为1至500字符");return data(coupons.adminDisable(new CouponAdminRequest(actor(),id,version(body),null,null,null,null,key,reason.textValue().trim(),null)));}
    private <T>ServerResponseEntity<T> data(ServerResponseEntity<T> response){
        if(response==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(!response.isSuccess()){
            String code=response.getCode();
            throw ApiV1Exception.rejected(code==null||code.isBlank()||"00000".equals(code)?"SERVICE_UNAVAILABLE":code);
        }
        if(response.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return ServerResponseEntity.success(response.getData());
    }
    private static int version(JsonNode b){JsonNode v=b.get("version");if(v==null||!v.isIntegralNumber()||!v.canConvertToInt()||v.intValue()<1)throw ApiV1Exception.fieldError("VALIDATION_FAILED","version","必须为正整数");return v.intValue();}
    private static void only(JsonNode body,Set<String> fields){if(body==null||!body.isObject())throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","必须为JSON对象");body.fieldNames().forEachRemaining(k->{if(!fields.contains(k))throw ApiV1Exception.fieldError("VALIDATION_FAILED",k,"不支持此字段");});for(String f:fields)if(!body.has(f))throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"字段必填");}
}
