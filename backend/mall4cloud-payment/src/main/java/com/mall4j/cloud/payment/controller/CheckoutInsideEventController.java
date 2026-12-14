package com.mall4j.cloud.payment.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.dto.NormalizedPaymentEvent;
import com.mall4j.cloud.payment.dto.NormalizedRefundEvent;
import com.mall4j.cloud.payment.service.checkout.CheckoutInsideEventService;
import com.mall4j.cloud.payment.service.checkout.CheckoutPaymentException;
import com.mall4j.cloud.payment.service.checkout.InsideEventSignatureVerifier;
import com.mall4j.cloud.payment.vo.InsideEventAck;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Private adapter-to-payment boundary; never relies on browser identity or forwarded role headers. */
@RestController
@RequestMapping("/inside/events")
public class CheckoutInsideEventController {
    private static final String PAYMENT_PATH = "/mall4cloud_payment/inside/events/payment";
    private static final String REFUND_PATH = "/mall4cloud_payment/inside/events/refund";
    private static final Set<String> PAYMENT_FIELDS = Set.of("eventId", "channel", "providerTradeId", "paymentGroupId",
            "attemptId", "status", "amountFee", "currency", "occurredAt", "mode");
    private static final Set<String> REFUND_FIELDS = Set.of("eventId", "refundId", "providerRefundId", "status",
            "amountFee", "currency", "occurredAt");

    @Autowired private ObjectMapper objectMapper;
    @Autowired private InsideEventSignatureVerifier verifier;
    @Autowired private CheckoutInsideEventService events;

    @PostMapping("/payment")
    public ServerResponseEntity<InsideEventAck> payment(
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestHeader(value = "X-Inside-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Inside-Nonce", required = false) String nonce,
            @RequestHeader(value = "X-Inside-Signature", required = false) String signature,
            @RequestBody byte[] body) {
        verifier.verify("POST", PAYMENT_PATH, timestamp, nonce, signature, body);
        NormalizedPaymentEvent event = parse(body, PAYMENT_FIELDS, NormalizedPaymentEvent.class);
        return ServerResponseEntity.success(events.payment(key, event));
    }

    @PostMapping("/refund")
    public ServerResponseEntity<InsideEventAck> refund(
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestHeader(value = "X-Inside-Timestamp", required = false) String timestamp,
            @RequestHeader(value = "X-Inside-Nonce", required = false) String nonce,
            @RequestHeader(value = "X-Inside-Signature", required = false) String signature,
            @RequestBody byte[] body) {
        verifier.verify("POST", REFUND_PATH, timestamp, nonce, signature, body);
        NormalizedRefundEvent event = parse(body, REFUND_FIELDS, NormalizedRefundEvent.class);
        return ServerResponseEntity.success(events.refund(key, event));
    }

    private <T> T parse(byte[] body, Set<String> fields, Class<T> type) {
        try {
            JsonNode node = objectMapper.readTree(body);
            if (node == null || !node.isObject()) throw invalid();
            var names = node.fieldNames();
            java.util.HashSet<String> found = new java.util.HashSet<>();
            names.forEachRemaining(found::add);
            if (!fields.equals(found)) throw invalid();
            return objectMapper.treeToValue(node, type);
        } catch (CheckoutPaymentException ex) { throw ex; }
        catch (Exception ex) { throw invalid(); }
    }

    private CheckoutPaymentException invalid() {
        return new CheckoutPaymentException("INVALID_REQUEST", "内部事件 JSON 字段缺失、类型错误或包含未知字段");
    }

    @ExceptionHandler(CheckoutPaymentException.class)
    public ServerResponseEntity<Map<String, Object>> paymentError(CheckoutPaymentException ex) {
        ServerResponseEntity<Map<String, Object>> response = new ServerResponseEntity<>();
        response.setCode(ex.getReason());
        response.setMsg(ex.getMessage());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", ex.getReason());
        data.putAll(ex.getDetails());
        response.setData(data);
        return response;
    }
}
