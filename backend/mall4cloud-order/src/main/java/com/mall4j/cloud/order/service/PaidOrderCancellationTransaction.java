package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.order.dto.app.AftersaleApplyRequest;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.vo.app.CancelOrderResultVO;
import io.seata.core.context.RootContext;
import io.seata.spring.annotation.GlobalLock;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Optional;
import static com.mall4j.cloud.order.service.PaidOrderCancellationService.hash;

/** A paid cancellation is a full, guarded aftersale using the original refund outbox. */
@Service
public class PaidOrderCancellationTransaction {
    private final CheckoutMapper checkout;
    private final ConsumerOrderQueryMapper orders;
    private final AftersaleMapper refunds;
    private final ConsumerAftersaleService aftersales;
    private final MerchantAftersaleService approval;
    private final ObjectMapper json;
    private final PaidCancellationMutex mutex;
    public PaidOrderCancellationTransaction(CheckoutMapper checkout, ConsumerOrderQueryMapper orders,
            AftersaleMapper refunds, ConsumerAftersaleService aftersales, MerchantAftersaleService approval,
            ObjectMapper json, PaidCancellationMutex mutex) {
        this.checkout=checkout; this.orders=orders; this.refunds=refunds;
        this.aftersales=aftersales; this.approval=approval; this.json=json; this.mutex=mutex;
    }

    @GlobalTransactional(name="paid-order-cancellation",rollbackFor=Exception.class)
    @Transactional(rollbackFor=Exception.class, isolation=Isolation.READ_COMMITTED)
    public Optional<CancelOrderResultVO> create(PaidOrderCancellationService.Intent input) {
        var identity=BusinessAccess.identity(0);
        long user=identity.getUserId(), orderId=input.orderId();
        String path=input.path(), key=input.key();
        // Serialize before either idempotency INSERT can take a duplicate-key shared lock.
        mutex.acquire(user);
        // A normal poll need not write. This unlocked read is only a hint; it never authorizes replay.
        if (checkout.getOrderOperation(user, path, key) != null) return Optional.empty();
        var op=new CheckoutOrderOperation(); op.setUserId(user); op.setOperationPath(path);
        op.setIdempotencyKey(key); op.setRequestDigest(input.digest());
        // INSERT owns the new row until commit. A losing INSERT IGNORE may hold a shared
        // duplicate-key lock. Release it before attempting SELECT FOR UPDATE for the replay.
        int inserted = checkout.insertOrderOperationIgnore(op);
        if (inserted == 0) return Optional.empty();
        if (inserted != 1) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        refunds.insertFulfillmentGuard(orderId);
        if(!Long.valueOf(orderId).equals(refunds.lockFulfillmentGuard(orderId))) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        var order=orders.selectOwnedOrderForUpdate(orderId,user);
        if(order==null) throw ApiV1Exception.rejected("NOT_FOUND");
        if(!Long.valueOf(input.version()).equals(order.getVersion())) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if(!Integer.valueOf(2).equals(order.getStatus()) || !Integer.valueOf(1).equals(order.getIsPayed()))
            throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        var eligibility=aftersales.eligibility(identity,Long.toString(orderId));
        var nativeItems=orders.selectOwnedOrderItems(List.of(orderId),user);
        if(eligibility.getItems()==null || nativeItems==null || nativeItems.isEmpty()
                || eligibility.getItems().size()!=nativeItems.size()) throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
        var lines=eligibility.getItems().stream().map(item->{
            var nativeItem=nativeItems.stream().filter(n->n.getOrderItemId().toString().equals(item.orderItemId())).findFirst().orElseThrow(()->ApiV1Exception.rejected("AFTERSALE_INELIGIBLE"));
            if(item.refundableFee()==null || !nativeItem.getCount().equals(item.refundableQuantity())
                    || !item.allowedTypes().contains("REFUND_ONLY")) throw ApiV1Exception.rejected("AFTERSALE_INELIGIBLE");
            var line=new AftersaleApplyRequest.Line(); line.setOrderItemId(item.orderItemId());
            line.setQuantity(item.refundableQuantity()); line.setRefundGoodsFee(item.refundableFee()); return line;
        }).toList();
        var request=new AftersaleApplyRequest(); request.setOrderId(Long.toString(orderId));
        request.setVersion(input.version()); request.setType("REFUND_ONLY"); request.setReasonCode("OTHER");
        request.setDescription(input.reason()); request.setEvidenceFileIds(List.of());
        request.setRefundFreightFee(0L); request.setItems(lines);
        var after=aftersales.apply(identity,request,"paid-cancel-"+hash(user+"|"+key));
        approval.approveUnshippedCancellation(Long.parseLong(after.getAftersaleId()),user);
        try {
            if(checkout.completeOrderOperation(user,path,key,json.writeValueAsString(java.util.Map.of("aftersaleId",after.getAftersaleId())))!=1)
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        } catch(ApiV1Exception ex) { throw ex; }
        catch(Exception ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        return Optional.of(result(orderId,user,after.getAftersaleId()));
    }

    // A locally visible AT branch can still be rolled back by Seata. Read its persisted
    // result only after the writer's global lock is released, outside the original transaction.
    @GlobalLock(lockRetryInterval = 25, lockRetryTimes = 40)
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public Optional<CancelOrderResultVO> replay(PaidOrderCancellationService.Intent input) {
        if (RootContext.inGlobalTransaction() || !RootContext.requireGlobalLock())
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        long user = BusinessAccess.consumer();
        var stored = checkout.lockOrderOperation(user, input.path(), input.key());
        if (stored == null) return Optional.empty();
        if (!input.digest().equals(stored.getRequestDigest())) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        if (!"COMPLETED".equals(stored.getStatus())) return Optional.empty();
        String aftersaleId;
        try {
            aftersaleId = json.readTree(stored.getResultJson()).required("aftersaleId").asText();
        } catch (Exception invalidResult) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if (!aftersaleId.matches("[1-9][0-9]{0,18}")) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        return Optional.of(result(input.orderId(), user, aftersaleId));
    }

    private CancelOrderResultVO result(long orderId,long user,String aftersaleId) {
        var order=orders.selectOwnedOrder(orderId,user);
        var group=checkout.getPaymentGroupByOrder(orderId,user);
        if(order==null || group==null) throw ApiV1Exception.rejected("NOT_FOUND");
        var after=aftersales.detail(BusinessAccess.identity(0),aftersaleId);
        if (after == null || !aftersaleId.equals(after.getAftersaleId())
                || !Long.toString(orderId).equals(after.getOrderId())) throw ApiV1Exception.rejected("NOT_FOUND");
        return new CancelOrderResultVO(Long.toString(orderId),order.getStatus(),after.getRefundId(),
                group.getPaymentGroupId(),false,null,"COMPLETED".equals(after.getStatus())?"COMPLETED":"PROCESSING");
    }
}
