package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.api.multishop.feign.FreightRuleFeignClient;
import org.springframework.stereotype.Service;
import java.util.*;

/** Freight is calculated from the shop's authoritative rule, never from client prices. */
@Service
public class FreightPricingService {
    private final FreightRuleFeignClient rules;
    public FreightPricingService(FreightRuleFeignClient rules){this.rules=rules;}
    public record Result(String status, Long fee, Long thresholdFee, long basisFee, Long differenceFee, Integer ruleVersion, String provinceId) { }
    public Result evaluate(long shopId, Long provinceId, long basisFee) {
        if(shopId<=0 || basisFee<0) throw new CheckoutException("VALIDATION_ERROR","店铺或商品金额无效");
        Map<String,Object> rule;
        try { var response=rules.rule(shopId); if(response==null || !response.isSuccess() || response.getData()==null)return new Result("SERVICE_UNAVAILABLE",null,null,basisFee,null,null,null); rule=response.getData(); }
        catch(RuntimeException ex){return new Result("SERVICE_UNAVAILABLE",null,null,basisFee,null,null,null);}
        if(!Boolean.TRUE.equals(rule.get("configured")))return new Result("NOT_CONFIGURED",null,null,basisFee,null,null,null);
        try {
            long defaultFee=amount(rule.get("defaultFee"));
            Long threshold=rule.get("freeThresholdFee")==null?null:amount(rule.get("freeThresholdFee"));
            int version=Math.toIntExact(amount(rule.get("version")));
            if(version<=0)throw new IllegalArgumentException();
            Long difference=threshold==null?null:Math.max(0,threshold-basisFee);
            if(provinceId==null || provinceId<=0)return new Result("ADDRESS_REQUIRED",null,threshold,basisFee,difference,version,null);
            Object regions=rule.get("regions"); if(!(regions instanceof List<?> list))throw new IllegalArgumentException();
            long delivery=defaultFee; Set<String> seen=new HashSet<>();
            for(Object raw:list) {
                if(!(raw instanceof Map<?,?> row) || !(row.get("provinceIds") instanceof List<?> ids) || ids.isEmpty())throw new IllegalArgumentException();
                long regional=amount(row.get("fixedFee"));
                for(Object id:ids) {String text=Objects.toString(id,""); if(!text.matches("[1-9][0-9]{0,18}") || !seen.add(text))throw new IllegalArgumentException(); if(text.equals(provinceId.toString()))delivery=regional;}
            }
            long fee=threshold!=null && basisFee>=threshold?0:delivery;
            return new Result("AVAILABLE",fee,threshold,basisFee,difference,version,provinceId.toString());
        }catch(RuntimeException ex){return new Result("SERVICE_UNAVAILABLE",null,null,basisFee,null,null,null);}
    }
    private long amount(Object raw){if(!(raw instanceof Number number))throw new IllegalArgumentException();long value=number.longValue();if(value<0 || value>1_000_000_000_000L)throw new IllegalArgumentException();return value;}
    public Result require(long shopId,Long provinceId,long basisFee){
        var result=evaluate(shopId,provinceId,basisFee);
        if("NOT_CONFIGURED".equals(result.status()))throw new CheckoutException("NOT_CONFIGURED","店铺尚未配置运费，暂不能结算",
            new com.mall4j.cloud.order.vo.app.CheckoutErrorData("NOT_CONFIGURED",null,null,null,null,
                Map.of("fieldErrors",Map.of("freightRule","店铺尚未配置运费，请联系商家完成配送设置"))));
        if(!"AVAILABLE".equals(result.status()))throw new CheckoutException(result.status(),"无法确认配送运费，请核对地址和店铺运费配置");
        return result;
    }
}
