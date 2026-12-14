package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.order.dto.app.AftersaleApplyRequest;
import com.mall4j.cloud.order.dto.app.CancelOrderRequest;
import com.mall4j.cloud.order.mapper.*;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.vo.app.CancelOrderResultVO;
import io.seata.spring.annotation.GlobalTransactional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import static com.mall4j.cloud.common.util.BusinessInput.*;

/** A paid cancellation is a full, guarded aftersale using the original refund outbox. */
@Service
public class PaidOrderCancellationService {
    private final CheckoutMapper checkout;
    private final ConsumerOrderQueryMapper orders;
    private final AftersaleMapper refunds;
    private final ConsumerAftersaleService aftersales;
    private final MerchantAftersaleService approval;
    private final ObjectMapper json;
    public PaidOrderCancellationService(CheckoutMapper checkout, ConsumerOrderQueryMapper orders,
            AftersaleMapper refunds, ConsumerAftersaleService aftersales, MerchantAftersaleService approval,
            ObjectMapper json) {
        this.checkout=checkout; this.orders=orders; this.refunds=refunds;
        this.aftersales=aftersales; this.approval=approval; this.json=json;
    }

    @GlobalTransactional(name="paid-order-cancellation",rollbackFor=Exception.class)
    @Transactional(rollbackFor=Exception.class)
    public CancelOrderResultVO cancel(long orderId, CancelOrderRequest input, String key) {
        var identity=BusinessAccess.identity(0); long user=identity.getUserId(); key(key);
        if(input==null || input.getVersion()==null || input.getVersion()<1 || input.getReason()==null
                || input.getReason().isBlank() || input.getReason().length()>200
                || input.getReason().chars().anyMatch(Character::isISOControl)
                || !input.getUnknownFields().isEmpty()) throw field("body","请提供有效版本和1至200字符取消原因");
        String path="/mall4cloud_order/a/orders/"+orderId+"/cancel-paid";
        String digest=hash("POST\n"+path+"\n"+input.getVersion()+"\n"+input.getReason());
        var op=new CheckoutOrderOperation(); op.setUserId(user); op.setOperationPath(path);
        op.setIdempotencyKey(key); op.setRequestDigest(digest); checkout.insertOrderOperationIgnore(op);
        var stored=checkout.lockOrderOperation(user,path,key);
        if(stored==null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(!digest.equals(stored.getRequestDigest())) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        if("COMPLETED".equals(stored.getStatus())) {
            try { return result(orderId,user,json.readTree(stored.getResultJson()).get("aftersaleId").asText()); }
            catch(ApiV1Exception ex) { throw ex; }
            catch(Exception ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        }
        refunds.insertFulfillmentGuard(orderId);
        if(!Long.valueOf(orderId).equals(refunds.lockFulfillmentGuard(orderId))) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        var order=orders.selectOwnedOrderForUpdate(orderId,user);
        if(order==null) throw ApiV1Exception.rejected("NOT_FOUND");
        if(!Long.valueOf(input.getVersion()).equals(order.getVersion())) throw ApiV1Exception.rejected("VERSION_CONFLICT");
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
        request.setVersion(input.getVersion()); request.setType("REFUND_ONLY"); request.setReasonCode("OTHER");
        request.setDescription(input.getReason()); request.setEvidenceFileIds(List.of());
        request.setRefundFreightFee(0L); request.setItems(lines);
        var after=aftersales.apply(identity,request,"paid-cancel-"+hash(user+"|"+key));
        approval.approveUnshippedCancellation(Long.parseLong(after.getAftersaleId()),user);
        try {
            if(checkout.completeOrderOperation(user,path,key,json.writeValueAsString(java.util.Map.of("aftersaleId",after.getAftersaleId())))!=1)
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        } catch(ApiV1Exception ex) { throw ex; }
        catch(Exception ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        return result(orderId,user,after.getAftersaleId());
    }
    private CancelOrderResultVO result(long orderId,long user,String aftersaleId) {
        var order=orders.selectOwnedOrder(orderId,user);
        var after=aftersales.detail(BusinessAccess.identity(0),aftersaleId);
        var group=checkout.getPaymentGroupByOrder(orderId,user);
        if(order==null || group==null) throw ApiV1Exception.rejected("NOT_FOUND");
        return new CancelOrderResultVO(Long.toString(orderId),order.getStatus(),after.getRefundId(),
                group.getPaymentGroupId(),false,null,"COMPLETED".equals(after.getStatus())?"COMPLETED":"PROCESSING");
    }
    private String hash(String value) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8))); }
        catch(Exception ex) { throw new IllegalStateException(ex); }
    }
}
