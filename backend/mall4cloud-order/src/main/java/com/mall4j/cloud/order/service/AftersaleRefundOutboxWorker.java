package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.dto.AftersaleRefundCreateDTO;
import com.mall4j.cloud.api.order.feign.AftersaleRefundFeignClient;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleRefundAuthorization;
import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Set;

/** Short database claims, followed by work without a held order connection. */
@Service
public class AftersaleRefundOutboxWorker {
    private final AftersaleMapper mapper;
    private final AftersaleRefundFeignClient payment;
    private final MerchantAftersaleService aftersales;

    public AftersaleRefundOutboxWorker(AftersaleMapper mapper, AftersaleRefundFeignClient payment,
                                      MerchantAftersaleService aftersales) {
        this.mapper=mapper;
        this.payment=payment;
        this.aftersales=aftersales;
    }

    @Transactional(propagation=Propagation.REQUIRES_NEW, isolation=Isolation.READ_COMMITTED, rollbackFor=Exception.class)
    public AftersaleRefundOutbox claimOne() {
        var batch=mapper.lockRefundOutbox(1);
        if(batch==null||batch.isEmpty()) return null;
        var item=batch.get(0);
        if(mapper.claimRefundOutbox(item)!=1) throw new IllegalStateException("Refund claim changed");
        item.setStatus("PROCESSING");
        item.setAttemptCount(Math.addExact(item.getAttemptCount(),1));
        return item;
    }

    /** Called outside the claim transaction. Payment may call back into the order service. */
    public String dispatchClaim(AftersaleRefundOutbox item) {
        var auth=mapper.getRefundAuthorization(item.getBusinessKey(),item.getAuthorizationId());
        if(!validAuthorization(item,auth)) throw new IllegalStateException("Refund authorization mismatch");
        var after=mapper.getMerchant(auth.getAftersaleId(),auth.getShopId());
        if(after==null||!Objects.equals(after.getAftersaleId(),auth.getAftersaleId())
                ||!Objects.equals(after.getOrderId(),auth.getOrderId())||!Objects.equals(after.getUserId(),auth.getUserId())
                ||!Objects.equals(after.getShopId(),auth.getShopId())||!Objects.equals(after.getRefundAuthorizationId(),auth.getAuthorizationId())
                ||!Objects.equals(after.getRefundGoodsFee(),auth.getRefundGoodsFee())||!Objects.equals(after.getRefundFreightFee(),auth.getRefundFreightFee())
                ||!Set.of("REFUNDING","COMPLETED").contains(after.getStatus()))
            throw new IllegalStateException("Refund aftersale mismatch");
        if("COMPLETED".equals(after.getStatus())) return null;
        if(auth.getAmountFee()==0) {
            aftersales.settleZeroRefund(item.getBusinessKey(),item.getAuthorizationId());
            return null;
        }
        var response=payment.createOrRecover(new AftersaleRefundCreateDTO(item.getBusinessKey(),item.getAuthorizationId()));
        if(response==null||!response.isSuccess()||response.getData()==null) throw new IllegalStateException("Refund response unavailable");
        var refund=response.getData();
        if(refund.refundId()==null||!refund.refundId().matches("[1-9][0-9]{0,18}")
                ||!Objects.equals(String.valueOf(auth.getAftersaleId()),refund.aftersaleId())
                ||!Objects.equals(String.valueOf(auth.getOrderId()),refund.orderId())
                ||!Objects.equals(auth.getAmountFee(),refund.amountFee())||!Objects.equals(auth.getCurrency(),refund.currency())
                ||refund.status()==null||!Set.of("PENDING","PROCESSING","SUCCEEDED","FAILED","UNKNOWN").contains(refund.status()))
            throw new IllegalStateException("Refund response mismatch");
        return refund.refundId();
    }

    private boolean validAuthorization(AftersaleRefundOutbox item,AftersaleRefundAuthorization auth) {
        if(item.getAuthorizationId()==null||item.getAuthorizationId().isBlank()||auth==null
                ||auth.getAftersaleId()==null||auth.getAftersaleId()<=0||auth.getOrderId()==null||auth.getOrderId()<=0
                ||auth.getUserId()==null||auth.getUserId()<=0||auth.getShopId()==null||auth.getShopId()<=0
                ||!Objects.equals(item.getBusinessKey(),auth.getBusinessKey())||!Objects.equals(item.getAuthorizationId(),auth.getAuthorizationId())
                ||!Objects.equals(item.getBusinessKey(),"aftersale:"+auth.getAftersaleId())||!"CNY".equals(auth.getCurrency())
                ||auth.getAmountFee()==null||auth.getRefundGoodsFee()==null||auth.getRefundFreightFee()==null
                ||auth.getRefundGoodsFee()<0||auth.getRefundFreightFee()<0) return false;
        try { return Math.addExact(auth.getRefundGoodsFee(),auth.getRefundFreightFee())==auth.getAmountFee(); }
        catch(ArithmeticException overflow) { return false; }
    }

    /** A stale lease cannot overwrite another worker or a completed result event. */
    @Transactional(propagation=Propagation.REQUIRES_NEW, isolation=Isolation.READ_COMMITTED, rollbackFor=Exception.class)
    public boolean finishClaim(AftersaleRefundOutbox item,boolean success) {
        return mapper.finishRefundClaim(item,success?"SENT":"UNKNOWN",success?null:"SERVICE_UNAVAILABLE")==1;
    }

    public void publishReference(AftersaleRefundOutbox item,String refundId) {
        if(refundId!=null) aftersales.recordRefundReference(item.getBusinessKey(),item.getAuthorizationId(),refundId);
    }
}
