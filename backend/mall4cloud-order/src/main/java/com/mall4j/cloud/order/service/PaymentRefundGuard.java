package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.feign.CheckoutPaymentFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.stereotype.Service;

import java.util.Objects;

/** Refund facts belong to payment; unknown results must never enable shipping. */
@Service
public class PaymentRefundGuard {
    private final CheckoutPaymentFeignClient payments;
    public PaymentRefundGuard(CheckoutPaymentFeignClient payments) { this.payments=payments; }
    /** The group comes from the owned local order lookup, never a browser request. */
    public boolean hasUnresolved(CheckoutPaymentGroupVO group,Long userId) {
        if (group == null || group.getPaymentGroupId() == null || group.getPaymentGroupId().isBlank()
                || userId == null || userId <= 0) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (Long.valueOf(0).equals(group.getPayableFee())) {
            // Internally settled zero-cash and points-exchange groups intentionally
            // have no payment attempt or cash refund. Their aftersales remain guarded
            // by the calling order's fulfillment lock and blocking-aftersale check.
            if (!Objects.equals(group.getUserId(), userId) || !"PAID".equals(group.getStatus())
                    || !verifiedZeroMarker(group)) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
            return false;
        }
        return hasUnresolved(group.getPaymentGroupId(),userId);
    }
    private boolean verifiedZeroMarker(CheckoutPaymentGroupVO group) {
        String id=group.getPaymentGroupId(), marker=group.getSettlementAttemptId();
        if (id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            return ("zero"+id.replace("-", "")).equals(marker);
        }
        return id.matches("exchange-[0-9a-f]{27}")
                && ("zero"+PaidOrderCancellationService.hash(id).substring(0,32)).equals(marker);
    }
    public boolean hasUnresolved(String groupId,Long userId) {
        try {
            var result=payments.hasUnresolvedRefunds(groupId,userId);
            if(result==null || !result.isSuccess() || result.getData()==null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            return result.getData();
        } catch(ApiV1Exception error) { throw error; }
        catch(RuntimeException error) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }
}
