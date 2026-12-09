package com.mall4j.cloud.api.multishop.dto;

import java.util.Map;
import java.util.List;

public record MarketingCouponReservationRequest(Long userId,String businessKey,String paymentGroupId,
        String couponId,String platformCouponId,Map<String,String> shopCouponIds,Map<String,Long> discountByShop,
        Map<String,Long> discountByCouponInstance,String requestDigest,List<MarketingCouponLine> lines) {
    public MarketingCouponReservationRequest(Long userId,String businessKey,String paymentGroupId,
            String couponId,String platformCouponId,Map<String,String> shopCouponIds,Map<String,Long> discountByShop,
            Map<String,Long> discountByCouponInstance,String requestDigest) {
        this(userId,businessKey,paymentGroupId,couponId,platformCouponId,shopCouponIds,discountByShop,
                discountByCouponInstance,requestDigest,null);
    }
}
