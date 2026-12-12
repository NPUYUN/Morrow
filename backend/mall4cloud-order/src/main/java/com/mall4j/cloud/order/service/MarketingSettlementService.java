package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.user.dto.PointsGrantRequest;
import com.mall4j.cloud.api.user.dto.PointsSettlementRequest;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponSettlementRequest;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.mapper.MarketingSettlementMapper;
import com.mall4j.cloud.order.model.MarketingPaymentFacts;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reconciles marketing points from the persisted paid-order snapshot after the trusted payment event. */
@Service
public class MarketingSettlementService {
    @Autowired private CommercialSettlementService commercialSettlement;
    @Value("${morrow.marketing.transactions-enabled:false}") private boolean marketingTransactionsEnabled;
    private final MarketingSettlementMapper mapper;
    private final PointsFeignClient points;
    private final CouponFeignClient coupons;
    @Autowired private MarketingRefundOutboxService refundOutbox;
    public MarketingSettlementService(MarketingSettlementMapper mapper,PointsFeignClient points,CouponFeignClient coupons){this.mapper=mapper;this.points=points;this.coupons=coupons;}

    public void confirmPaid(List<Long> orderIds) {
        // Do not issue irreversible purchase rewards before R09 reversal is available.
        if (!marketingTransactionsEnabled&&(refundOutbox==null||!refundOutbox.requiresPaidSettlement(orderIds)) && !commercialSettlement.hasActivity(orderIds)) return;
        confirmPaidObligation(orderIds);
    }

    @Scheduled(fixedDelayString="${morrow.marketing.paid-recovery-poll-ms:10000}")
    public void recoverPendingPaid() {
        for(String group:refundOutbox.pendingPaidGroups()) {
            try{confirmPaidObligation(refundOutbox.orderIds(group));}
            catch(RuntimeException error){ /* The persisted obligation remains PENDING for the next attempt. */ }
        }
    }

    private void confirmPaidObligation(List<Long> orderIds) {
        if(orderIds==null||orderIds.isEmpty()) return;
        MarketingPaymentFacts facts=mapper.getPaidGroupForOrders(orderIds,orderIds.stream().distinct().toList().size());
        // Legacy orders without quote/settlement snapshots remain on their original payment path.
        if(facts==null||facts.getUserId()==null||facts.getPaymentGroupId()==null) return;
        commercialSettlement.consume(orderIds);
        Long paidGoods=mapper.sumPaidGoodsFee(orderIds);
        if(paidGoods==null||paidGoods<0) throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        refundOutbox.beginPaid(facts.getUserId(),facts.getPaymentGroupId(),paidGoods);
        var required=refundOutbox.paidRights(facts.getUserId(),facts.getPaymentGroupId());
        String eventKey="payment-event-"+(facts.getSettlementAttemptId()==null?facts.getPaymentGroupId():facts.getSettlementAttemptId());
        ServerResponseEntity<Map<String,Object>> consumed=points.confirmPaid(new PointsSettlementRequest(facts.getUserId(),facts.getPaymentGroupId(),eventKey));
        if(consumed==null||!consumed.isSuccess()||consumed.getData()==null) throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        if(!Set.of(required.pointsFee()>0?"CONSUMED":"NOT_REQUIRED").contains(String.valueOf(consumed.getData().get("status"))))
            throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        ServerResponseEntity<Map<String,Object>> couponUse=coupons.confirmPaid(new MarketingCouponSettlementRequest(
                facts.getUserId(),facts.getPaymentGroupId(),eventKey));
        if(couponUse==null||!couponUse.isSuccess()||couponUse.getData()==null) throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        if(!(required.couponInstances()>0?Set.of("USED"):Set.of("NOT_FOUND","NOT_REQUIRED")).contains(String.valueOf(couponUse.getData().get("status"))))
            throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        long rewardPoints=paidGoods/100;
        if(rewardPoints>0) {
            ServerResponseEntity<Map<String,Object>> granted=points.grant(new PointsGrantRequest(facts.getUserId(),"PURCHASE_REWARD",
                "purchase-reward-"+facts.getPaymentGroupId(),rewardPoints,"订单支付消费奖励",null));
            if(granted==null||!granted.isSuccess()||granted.getData()==null) throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        }
        refundOutbox.completePaid(facts.getUserId(),facts.getPaymentGroupId());
    }
}
