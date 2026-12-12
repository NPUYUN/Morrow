package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.feign.CheckoutPaymentFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.stereotype.Service;

/** Refund facts belong to payment; unknown results must never enable shipping. */
@Service
public class PaymentRefundGuard {
    private final CheckoutPaymentFeignClient payments;
    public PaymentRefundGuard(CheckoutPaymentFeignClient payments) { this.payments=payments; }
    public boolean hasUnresolved(String groupId,Long userId) {
        try {
            var result=payments.hasUnresolvedRefunds(groupId,userId);
            if(result==null || !result.isSuccess() || result.getData()==null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            return result.getData();
        } catch(ApiV1Exception error) { throw error; }
        catch(RuntimeException error) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }
}
