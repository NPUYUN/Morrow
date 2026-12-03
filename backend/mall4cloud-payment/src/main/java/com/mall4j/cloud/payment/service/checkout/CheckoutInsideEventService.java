package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.payment.dto.NormalizedPaymentEvent;
import com.mall4j.cloud.payment.dto.NormalizedRefundEvent;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.mapper.AftersaleRefundMapper;
import com.mall4j.cloud.payment.model.AftersaleRefund;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.model.CheckoutPaymentEvent;
import com.mall4j.cloud.payment.model.CheckoutRefundIntent;
import com.mall4j.cloud.payment.vo.InsideEventAck;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Date;
import java.util.HexFormat;
import java.util.Set;

@Service
public class CheckoutInsideEventService {
    private static final String PAYMENT_PATH = "/mall4cloud_payment/inside/events/payment";
    private static final String REFUND_PATH = "/mall4cloud_payment/inside/events/refund";
    @Autowired private CheckoutPaymentAttemptMapper mapper;
    @Autowired(required = false) private AftersaleRefundMapper aftersaleRefundMapper;
    @Autowired(required = false) private AftersaleRefundService aftersaleRefundService;
    @Autowired private CheckoutPaymentSettlementService settlementService;
    @Autowired private ObjectMapper objectMapper;

    public InsideEventAck payment(String key, NormalizedPaymentEvent event) {
        validateKey(key);
        validatePayment(event);
        CheckoutPaymentAttempt attempt = mapper.getByIdInternal(event.attemptId());
        if (attempt == null || !event.paymentGroupId().equals(attempt.getPaymentGroupId())) {
            throw new CheckoutPaymentException("PAYMENT_ATTEMPT_NOT_FOUND", "支付尝试与支付组不匹配");
        }
        if (!event.channel().equals(attempt.getChannel()) || !event.mode().equals(attempt.getMode())
                || (attempt.getProviderTradeNo() != null && !event.providerTradeId().equals(attempt.getProviderTradeNo()))) {
            throw new CheckoutPaymentException("SIGNATURE_INVALID", "内部事件的渠道、模式或原交易号与支付尝试不匹配");
        }
        if (!"CNY".equals(event.currency()) || !event.amountFee().equals(attempt.getPayableFee())) {
            throw new CheckoutPaymentException("CALLBACK_AMOUNT_MISMATCH", "支付回调金额或币种与支付尝试不匹配");
        }
        String businessKey = event.channel() + ":" + event.providerTradeId() + ":" + event.status();
        CheckoutPaymentEvent ledger = reserve("PAYMENT", businessKey, PAYMENT_PATH, key, event.eventId(), digest(event));
        if ("COMPLETED".equals(ledger.getStatus())) return new InsideEventAck(event.eventId(), "ACCEPTED");
        settlementService.apply(attempt, new PaymentProviderResult(event.status(), event.currency(), event.amountFee(),
                event.providerTradeId(), Date.from(event.occurredAt()), null));
        complete(ledger.getEventId(), new InsideEventAck(event.eventId(), "ACCEPTED"));
        return new InsideEventAck(event.eventId(), "ACCEPTED");
    }

    public InsideEventAck refund(String key, NormalizedRefundEvent event) {
        validateKey(key);
        validateRefund(event);
        AftersaleRefund ordinary = aftersaleRefundMapper == null ? null : aftersaleRefundMapper.getByRefundId(event.refundId());
        if (ordinary != null) return ordinaryRefund(key, event, ordinary);
        CheckoutRefundIntent intent = mapper.getRefundById(event.refundId());
        if (intent == null) throw new CheckoutPaymentException("PAYMENT_ATTEMPT_NOT_FOUND", "退款意图不存在");
        if (!event.currency().equals(intent.getCurrency()) || !event.amountFee().equals(intent.getAmountFee())
                || (intent.getProviderRefundId() != null && !intent.getProviderRefundId().equals(event.providerRefundId()))) {
            throw new CheckoutPaymentException("CALLBACK_AMOUNT_MISMATCH", "退款金额、币种或原退款号与退款意图不匹配");
        }
        String businessKey = event.refundId() + ":" + event.providerRefundId() + ":" + event.status();
        CheckoutPaymentEvent ledger = reserve("REFUND", businessKey, REFUND_PATH, key, event.eventId(), digest(event));
        if ("COMPLETED".equals(ledger.getStatus())) return new InsideEventAck(event.eventId(), "ACCEPTED");
        if (mapper.recordRefundEvent(event.refundId(), event.status(), event.providerRefundId()) != 1) {
            CheckoutRefundIntent latest = mapper.getRefundById(event.refundId());
            if (latest == null || !"SUCCEEDED".equals(latest.getStatus())) {
                throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "退款意图已变化，请使用新 nonce 和同一幂等键重试");
            }
        }
        complete(ledger.getEventId(), new InsideEventAck(event.eventId(), "ACCEPTED"));
        return new InsideEventAck(event.eventId(), "ACCEPTED");
    }

    private InsideEventAck ordinaryRefund(String key, NormalizedRefundEvent event, AftersaleRefund refund) {
        CheckoutPaymentAttempt attempt = mapper.getByIdInternal(refund.getAttemptId());
        if (attempt == null || !"SUCCEEDED".equals(attempt.getStatus())
                || !refund.getAttemptId().equals(attempt.getAttemptId())
                || !refund.getPaymentGroupId().equals(attempt.getPaymentGroupId())
                || !refund.getUserId().equals(attempt.getUserId())
                || !refund.getChannel().equals(attempt.getChannel()) || !refund.getMode().equals(attempt.getMode())) {
            throw new CheckoutPaymentException("CALLBACK_AMOUNT_MISMATCH", "退款回调无法关联到可信的原支付尝试");
        }
        if (!event.currency().equals(refund.getCurrency()) || !event.amountFee().equals(refund.getAmountFee())
                || (refund.getProviderRefundId() != null && !refund.getProviderRefundId().equals(event.providerRefundId()))) {
            throw new CheckoutPaymentException("CALLBACK_AMOUNT_MISMATCH", "退款金额、币种或原退款号与退款授权不匹配");
        }
        String businessKey = event.refundId() + ":" + event.providerRefundId() + ":" + event.status();
        CheckoutPaymentEvent ledger = reserve("REFUND", businessKey, REFUND_PATH, key, event.eventId(), digest(event));
        if ("COMPLETED".equals(ledger.getStatus())) return new InsideEventAck(event.eventId(), "ACCEPTED");
        if (aftersaleRefundService == null || !aftersaleRefundService.applyVerifiedChannelEvent(event)) {
            throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "售后退款结果正在恢复，请使用同一事件重试");
        }
        complete(ledger.getEventId(), new InsideEventAck(event.eventId(), "ACCEPTED"));
        return new InsideEventAck(event.eventId(), "ACCEPTED");
    }

    private CheckoutPaymentEvent reserve(String type, String businessKey, String path, String key,
                                         String eventId, String digest) {
        CheckoutPaymentEvent candidate = new CheckoutPaymentEvent();
        candidate.setEventId(eventId);
        candidate.setEventType(type);
        candidate.setBusinessKey(businessKey);
        candidate.setOperationPath(path);
        candidate.setIdempotencyKey(key);
        candidate.setRequestDigest(digest);
        mapper.insertEventIgnore(candidate);
        CheckoutPaymentEvent byId = mapper.getEventById(eventId);
        CheckoutPaymentEvent byBusiness = mapper.getEventByBusinessKey(type, businessKey);
        CheckoutPaymentEvent byKey = mapper.getEventByKey(type, path, key);
        CheckoutPaymentEvent existing = byId != null ? byId : (byBusiness != null ? byBusiness : byKey);
        if (existing == null) throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "内部事件登记未落定，请使用同一幂等键重试");
        if (!digest.equals(existing.getRequestDigest()) || !eventId.equals(existing.getEventId())) {
            throw new CheckoutPaymentException("IDEMPOTENCY_CONFLICT", "事件号、原交易号或幂等键已绑定到不同事件");
        }
        return existing;
    }

    private void complete(String eventId, Object result) {
        try {
            if (mapper.completeEvent(eventId, objectMapper.writeValueAsString(result)) != 1) {
                throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "事件已处理，结果记录正在恢复");
            }
        } catch (CheckoutPaymentException ex) { throw ex; }
        catch (Exception ex) { throw new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "事件结果暂未落定，请使用同一幂等键重试"); }
    }

    private String digest(Object value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(objectMapper.writeValueAsBytes(value))); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }

    private void validatePayment(NormalizedPaymentEvent e) {
        if (e == null || !id(e.eventId(), 80) || !Set.of("ALIPAY", "WECHAT", "PAYPAL", "BALANCE").contains(e.channel())
                || !id(e.providerTradeId(), 80) || !id(e.paymentGroupId(), 80) || !id(e.attemptId(), 80)
                || !Set.of("PENDING", "PROCESSING", "SUCCEEDED", "FAILED", "UNKNOWN", "CLOSED").contains(e.status())
                || !money(e.amountFee()) || !"CNY".equals(e.currency()) || e.occurredAt() == null
                || !Set.of("TEST", "SANDBOX", "LIVE").contains(e.mode())) {
            throw new CheckoutPaymentException("INVALID_REQUEST", "NormalizedPaymentEvent 字段不符合 v1 约束");
        }
    }

    private void validateRefund(NormalizedRefundEvent e) {
        if (e == null || !id(e.eventId(), 80) || e.refundId() == null || !e.refundId().matches("[1-9][0-9]{0,18}")
                || !id(e.providerRefundId(), 80) || !Set.of("PROCESSING", "SUCCEEDED", "FAILED", "UNKNOWN").contains(e.status())
                || !money(e.amountFee()) || !"CNY".equals(e.currency()) || e.occurredAt() == null) {
            throw new CheckoutPaymentException("INVALID_REQUEST", "NormalizedRefundEvent 字段不符合 v1 约束");
        }
        try { Long.parseLong(e.refundId()); }
        catch (NumberFormatException ex) { throw new CheckoutPaymentException("INVALID_REQUEST", "refundId 超出 Long 范围"); }
    }

    private boolean id(String value, int max) { return value != null && value.length() <= max && value.matches("[A-Za-z0-9_-]+"); }
    private boolean money(Long value) { return value != null && value >= 0 && value <= 1_000_000_000_000L; }
    private void validateKey(String key) {
        if (key == null || !key.matches("[A-Za-z0-9_-]{16,128}"))
            throw new CheckoutPaymentException("IDEMPOTENCY_KEY_REQUIRED", "内部事件必须提供有效的 Idempotency-Key");
    }
}
