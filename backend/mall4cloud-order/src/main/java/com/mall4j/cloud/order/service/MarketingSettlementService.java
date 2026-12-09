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

import java.util.List;
import java.util.Map;

/** Reconciles marketing points from the persisted paid-order snapshot after the trusted payment event. */
@Service
public class MarketingSettlementService {
    @Value("${morrow.marketing.transactions-enabled:false}") private boolean marketingTransactionsEnabled;
    private final MarketingSettlementMapper mapper;
    private final PointsFeignClient points;
    private final CouponFeignClient coupons;
    public MarketingSettlementService(MarketingSettlementMapper mapper,PointsFeignClient points,CouponFeignClient coupons){this.mapper=mapper;this.points=points;this.coupons=coupons;}

    public void confirmPaid(List<Long> orderIds) {
        // Do not issue irreversible purchase rewards before R09 reversal is available.
        if (!marketingTransactionsEnabled) return;
        if(orderIds==null||orderIds.isEmpty()) return;
        MarketingPaymentFacts facts=mapper.getPaidGroupForOrders(orderIds,orderIds.stream().distinct().toList().size());
        // Legacy orders without quote/settlement snapshots remain on their original payment path.
        if(facts==null||facts.getUserId()==null||facts.getPaymentGroupId()==null) return;
        String eventKey="payment-event-"+(facts.getSettlementAttemptId()==null?facts.getPaymentGroupId():facts.getSettlementAttemptId());
        ServerResponseEntity<Map<String,Object>> consumed=points.confirmPaid(new PointsSettlementRequest(facts.getUserId(),facts.getPaymentGroupId(),eventKey));
        if(consumed==null||!consumed.isSuccess()||consumed.getData()==null) throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        ServerResponseEntity<Map<String,Object>> couponUse=coupons.confirmPaid(new MarketingCouponSettlementRequest(
                facts.getUserId(),facts.getPaymentGroupId(),eventKey));
        if(couponUse==null||!couponUse.isSuccess()||couponUse.getData()==null) throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        Long paidGoods=mapper.sumPaidGoodsFee(orderIds);
        if(paidGoods==null||paidGoods<0) throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        long rewardPoints=paidGoods/100;
        if(rewardPoints==0) return;
        ServerResponseEntity<Map<String,Object>> granted=points.grant(new PointsGrantRequest(facts.getUserId(),"PURCHASE_REWARD",
                "purchase-reward-"+facts.getPaymentGroupId(),rewardPoints,"订单支付消费奖励",null));
        if(granted==null||!granted.isSuccess()||granted.getData()==null) throw new Mall4cloudException(ResponseEnum.EXCEPTION);
    }
}
