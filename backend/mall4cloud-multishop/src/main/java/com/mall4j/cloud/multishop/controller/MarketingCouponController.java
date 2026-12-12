package com.mall4j.cloud.multishop.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.MarketingCouponService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;

@RestController
public class MarketingCouponController {
    private final MarketingCouponService coupons;
    public MarketingCouponController(MarketingCouponService coupons){this.coupons=coupons;}

    @GetMapping("/ua/coupons/available")
    public ServerResponseEntity<Map<String,Object>> available(@RequestParam String spuId, @RequestParam(defaultValue="1") int pageNum, @RequestParam(defaultValue="20") int pageSize) {
        return ServerResponseEntity.success(coupons.availableForProduct(id(spuId,"spuId"), pageNum, pageSize, null));
    }

    @GetMapping("/ua/coupons/page")
    public ServerResponseEntity<Map<String,Object>> publicPage(@RequestParam(defaultValue="1") int pageNum,
            @RequestParam(defaultValue="20") int pageSize,@RequestParam(required=false) String shopId){
        return ServerResponseEntity.success(coupons.publicPage(pageNum,pageSize,shopId==null?null:id(shopId,"shopId")));
    }

    @GetMapping("/m/coupons/page")
    public ServerResponseEntity<Map<String,Object>> merchantPage(@RequestParam(defaultValue="1") int pageNum,
            @RequestParam(defaultValue="20") int pageSize,@RequestParam(required=false) String keyword,
            @RequestParam(required=false) String status){
        return ServerResponseEntity.success(coupons.page("SHOP",coupons.merchantShopId(),pageNum,pageSize,keyword,status));
    }
    @GetMapping("/m/coupons")
    public ServerResponseEntity<Map<String,Object>> merchantDetail(@RequestParam String couponId){return ServerResponseEntity.success(coupons.detail("SHOP",coupons.merchantShopId(),id(couponId,"couponId")));}
    @PostMapping("/m/coupons")
    public ServerResponseEntity<Map<String,Object>> create(@RequestBody JsonNode body){return ServerResponseEntity.success(coupons.create("SHOP",coupons.merchantShopId(),actor(),body));}
    @PutMapping("/m/coupons")
    public ServerResponseEntity<Map<String,Object>> update(@RequestBody JsonNode body){return ServerResponseEntity.success(coupons.update("SHOP",coupons.merchantShopId(),actor(),body));}
    @DeleteMapping("/m/coupons")
    public ServerResponseEntity<Void> delete(@RequestParam String couponId,@RequestParam int version){coupons.delete("SHOP",coupons.merchantShopId(),id(couponId,"couponId"),version);return ServerResponseEntity.success();}
    @PostMapping("/m/coupons/{id}/publish")
    public ServerResponseEntity<Map<String,Object>> publish(@PathVariable String id,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){
        only(body,Set.of("version"));return ServerResponseEntity.success(coupons.publish("SHOP",coupons.merchantShopId(),actor(),id(id,"id"),positiveVersion(body),key));
    }
    @PostMapping("/m/coupons/{id}/disable")
    public ServerResponseEntity<Map<String,Object>> disable(@PathVariable String id,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){
        only(body,Set.of("version","reason"));return ServerResponseEntity.success(coupons.disable("SHOP",coupons.merchantShopId(),actor(),id(id,"id"),positiveVersion(body),text(body,"reason"),key));
    }

    private long actor(){var u=com.mall4j.cloud.common.security.AuthUserContext.get();if(u==null||u.getUserId()==null)throw ApiV1Exception.rejected("A00004");return u.getUserId();}
    private static void only(JsonNode body,Set<String> fields){if(body==null||!body.isObject())throw ApiV1Exception.fieldError("VALIDATION_FAILED","body","必须为JSON对象");body.fieldNames().forEachRemaining(k->{if(!fields.contains(k))throw ApiV1Exception.fieldError("VALIDATION_FAILED",k,"不支持此字段");});for(String f:fields)if(!body.has(f))throw ApiV1Exception.fieldError("VALIDATION_FAILED",f,"字段必填");}
    private static int positiveVersion(JsonNode body){JsonNode n=body.get("version");if(n==null||!n.isIntegralNumber()||!n.canConvertToInt()||n.intValue()<1)throw ApiV1Exception.fieldError("VALIDATION_FAILED","version","必须为正整数");return n.intValue();}
    private static String text(JsonNode body,String field){JsonNode n=body.get(field);if(n==null||!n.isTextual()||n.textValue().isBlank()||n.textValue().length()>500)throw ApiV1Exception.fieldError("VALIDATION_FAILED",field,"必须为1至500字符");return n.textValue().trim();}
    private static long id(String value,String field){try{if(value==null||!value.matches("[1-9][0-9]{0,18}"))throw new NumberFormatException();return Long.parseLong(value);}catch(RuntimeException e){throw ApiV1Exception.fieldError("VALIDATION_FAILED",field,"必须为Long范围内正十进制字符串");}}
}
