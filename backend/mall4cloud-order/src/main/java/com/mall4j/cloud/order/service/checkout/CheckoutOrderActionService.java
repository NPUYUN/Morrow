package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.order.dto.app.CancelOrderRequest;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.service.OrderService;
import com.mall4j.cloud.order.vo.app.CancelOrderResultVO;
import com.mall4j.cloud.order.vo.app.CheckoutCancellationVO;
import com.mall4j.cloud.order.vo.app.CheckoutErrorData;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.HexFormat;

@Service
public class CheckoutOrderActionService {
    @Autowired private CheckoutMapper mapper;
    @Autowired private CheckoutReplacementService replacementService;
    @Autowired private OrderService orderService;
    @Autowired private ObjectMapper objectMapper;

    public CancelOrderResultVO cancel(Long userId, Long orderId, String key, CancelOrderRequest request) {
        String path = "/mall4cloud_order/p/myOrder/cancel/" + orderId;
        if (key == null || key.isBlank()) {
            // Compatibility for the old uni-app route, which has no idempotency header or body.
            CheckoutCancellationVO result = replacementService.cancelAndRecompose(userId, orderId);
            return toResult(orderId, result, "COMPLETED");
        }
        if (!key.matches("[A-Za-z0-9_-]{16,128}")) throw new CheckoutException("IDEMPOTENCY_KEY_REQUIRED", "请提供有效的 Idempotency-Key");
        if (request != null && (request.getVersion() == null || request.getVersion() < 1
                || request.getReason() == null || request.getReason().isBlank() || request.getReason().length() > 200)) {
            throw new CheckoutException("VALIDATION_ERROR", "取消请求必须提供有效 version 和 1 至 200 字符 reason");
        }
        String digest = digest("PUT\n" + path + "\n" + (request == null ? "legacy" : request.getVersion() + "\n" + request.getReason()));
        CheckoutOrderOperation operation = new CheckoutOrderOperation();
        operation.setUserId(userId); operation.setOperationPath(path); operation.setIdempotencyKey(key);
        operation.setRequestDigest(digest);
        mapper.insertOrderOperationIgnore(operation);
        CheckoutOrderOperation stored = mapper.getOrderOperation(userId, path, key);
        if (stored == null) throw new CheckoutException("PAYMENT_IN_PROGRESS", "取消结果未落定，请使用同一幂等键查询或重试");
        if (!digest.equals(stored.getRequestDigest())) throw new CheckoutException("IDEMPOTENCY_CONFLICT", "该幂等键已用于不同的取消请求");
        if ("COMPLETED".equals(stored.getStatus())) return parse(stored.getResultJson());

        Order current = orderService.getOrderByOrderIdAndUserId(orderId, userId);
        if (request != null && !Long.valueOf(request.getVersion().longValue()).equals(current.getVersion())) {
            throw new CheckoutException("VERSION_CONFLICT", "订单版本已变化，请刷新后重试");
        }
        CancelOrderResultVO result;
        if (java.util.Objects.equals(current.getStatus(), OrderStatus.CLOSE.value())) {
            result = reconstructClosed(userId, current, orderId);
        } else {
            CheckoutCancellationVO cancellation = replacementService.cancelAndRecompose(userId, orderId,
                    request == null ? null : request.getVersion().longValue());
            result = toResult(orderId, cancellation, "COMPLETED");
        }
        complete(userId, path, key, result);
        return result;
    }

    private CancelOrderResultVO reconstructClosed(Long userId, Order order, Long orderId) {
        CheckoutPaymentGroupVO group = mapper.getLatestPaymentGroupByOrder(orderId, userId);
        if (group == null) return new CancelOrderResultVO(String.valueOf(orderId), OrderStatus.CLOSE.value(), null, null, false, null, "COMPLETED");
        List<Long> remaining = mapper.getPaymentGroupOrderIds(group.getPaymentGroupId());
        boolean requiresRequote = "REPLACED".equals(group.getStatus()) && remaining != null && !remaining.isEmpty()
                && group.getExpiresAtEpochMs() != null && group.getExpiresAtEpochMs() > Instant.now().toEpochMilli();
        return new CancelOrderResultVO(String.valueOf(orderId), OrderStatus.CLOSE.value(), null,
                group.getPaymentGroupId(), requiresRequote, null, "COMPLETED");
    }

    private CancelOrderResultVO toResult(Long orderId, CheckoutCancellationVO cancellation, String state) {
        return new CancelOrderResultVO(String.valueOf(orderId), OrderStatus.CLOSE.value(), null,
                cancellation.oldPaymentGroupId(), cancellation.replacementQuoteRequired(), null, state);
    }

    private void complete(Long userId, String path, String key, CancelOrderResultVO result) {
        try {
            if (mapper.completeOrderOperation(userId, path, key, objectMapper.writeValueAsString(result)) != 1)
                throw new CheckoutException("PAYMENT_IN_PROGRESS", "取消结果正在恢复，请使用同一幂等键重试");
        } catch (CheckoutException ex) { throw ex; }
        catch (Exception ex) { throw new CheckoutException("PAYMENT_IN_PROGRESS", "取消结果正在恢复，请使用同一幂等键重试"); }
    }

    private CancelOrderResultVO parse(String json) {
        try { return objectMapper.readValue(json, CancelOrderResultVO.class); }
        catch (Exception ex) { throw new CheckoutException("PAYMENT_IN_PROGRESS", "取消结果正在恢复，请使用同一幂等键重试"); }
    }

    private String digest(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }
}
