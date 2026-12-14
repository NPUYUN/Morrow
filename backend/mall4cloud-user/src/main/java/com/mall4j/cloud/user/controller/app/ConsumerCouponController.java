package com.mall4j.cloud.user.controller.app;

import com.mall4j.cloud.api.multishop.dto.CouponClaimRequest;
import com.mall4j.cloud.api.multishop.dto.CouponMineRequest;
import com.mall4j.cloud.api.multishop.dto.CouponEligibilityRequest;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/a/coupons")
public class ConsumerCouponController {
    private final CouponFeignClient coupons;
    public ConsumerCouponController(CouponFeignClient coupons){this.coupons=coupons;}
    @GetMapping("/eligibility")
    public ServerResponseEntity<Map<String,Object>> eligibility(@RequestParam String spuId, @RequestParam(defaultValue="1") int pageNum, @RequestParam(defaultValue="20") int pageSize) {
        var result=coupons.eligibility(new CouponEligibilityRequest(consumerId(),parse(spuId),pageNum,pageSize));
        if(result==null || !result.isSuccess() || result.getData()==null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return ServerResponseEntity.success(result.getData());
    }
    @GetMapping("/page")
    public ServerResponseEntity<Map<String,Object>> mine(@RequestParam(defaultValue="1")int pageNum,
            @RequestParam(defaultValue="20")int pageSize,@RequestParam(required=false)String instanceStatus){
        long user=consumerId();var result=coupons.mine(new CouponMineRequest(user,pageNum,pageSize,instanceStatus));
        if(result==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(!result.isSuccess())throw ApiV1Exception.rejected(result.getCode()==null||result.getCode().isBlank()?"SERVICE_UNAVAILABLE":result.getCode());
        if(result.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return ServerResponseEntity.success(result.getData());
    }
    @PostMapping("/{couponId}/claim")
    public ServerResponseEntity<Map<String,Object>> claim(@PathVariable String couponId,@RequestHeader("Idempotency-Key")String key){
        long user=consumerId(),id=parse(couponId);var result=coupons.claim(new CouponClaimRequest(id,user,key));
        if(result==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(!result.isSuccess())throw ApiV1Exception.rejected(result.getCode()==null||result.getCode().isBlank()?"SERVICE_UNAVAILABLE":result.getCode());
        if(result.getData()==null)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return ServerResponseEntity.success(result.getData());
    }
    private long consumerId(){var u=AuthUserContext.get();if(u==null||u.getUserId()==null)throw ApiV1Exception.rejected("A00004");if(!Integer.valueOf(0).equals(u.getSysType()))throw ApiV1Exception.rejected("FORBIDDEN");return u.getUserId();}
    private long parse(String value){try{if(value==null||!value.matches("[1-9][0-9]{0,18}"))throw new NumberFormatException();return Long.parseLong(value);}catch(RuntimeException e){throw ApiV1Exception.fieldError("VALIDATION_FAILED","couponId","必须为Long范围内正十进制字符串");}}
}
