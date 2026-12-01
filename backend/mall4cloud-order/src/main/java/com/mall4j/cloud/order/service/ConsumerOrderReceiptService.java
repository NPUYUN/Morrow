package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.app.VersionInput;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.vo.OrderShopVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

@Service
public class ConsumerOrderReceiptService {
    private static final Pattern LEAF_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9_-]{16,128}");
    private static final String PATH_PREFIX = "/mall4cloud_order/p/myOrder/receipt/";

    private final ConsumerOrderQueryService queryService;
    private final ConsumerOrderQueryMapper queryMapper;
    private final OrderMapper orderMapper;
    private final CheckoutMapper checkoutMapper;
    private final ConsumerOrderDetailService detailService;
    private final ObjectMapper objectMapper;

    public ConsumerOrderReceiptService(ConsumerOrderQueryService queryService, ConsumerOrderQueryMapper queryMapper,
                                       OrderMapper orderMapper, CheckoutMapper checkoutMapper,
                                       ConsumerOrderDetailService detailService, ObjectMapper objectMapper) {
        this.queryService = queryService; this.queryMapper = queryMapper; this.orderMapper = orderMapper;
        this.checkoutMapper = checkoutMapper; this.detailService = detailService; this.objectMapper = objectMapper;
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public OrderShopVO receive(UserInfoInTokenBO identity, String rawOrderId, VersionInput request, String suppliedKey) {
        long userId = queryService.requireConsumerUserId(identity);
        long orderId = parseOrderId(rawOrderId);
        boolean legacy = request == null;
        if (!legacy && (request.getVersion() == null || request.getVersion() < 1)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "version", "确认收货必须提供正整数 version");
        }
        if (!legacy && !request.getUnknownFields().isEmpty()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", request.getUnknownFields().get(0), "请求包含未定义字段");
        }
        String path = PATH_PREFIX + orderId;
        // The frozen ORD-005 contract also supports no-body callers. They serialize on
        // a stable operation key, then CAS the version read under the owned order lock.
        String intentVersion = legacy ? "LEGACY_NO_BODY" : String.valueOf(request.getVersion());
        String key = suppliedKey == null || suppliedKey.isBlank()
                ? "receipt_" + digest(userId + "\n" + path + "\n" + intentVersion).substring(0, 32)
                : suppliedKey;
        if (!IDEMPOTENCY_KEY.matcher(key).matches()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "Idempotency-Key", "幂等键长度须为16至128且仅含字母、数字、下划线或连字符");
        }
        String digest = digest("PUT\n" + path + "\n" + intentVersion);
        CheckoutOrderOperation operation = new CheckoutOrderOperation();
        operation.setUserId(userId); operation.setOperationPath(path); operation.setIdempotencyKey(key);
        operation.setRequestDigest(digest);
        checkoutMapper.insertOrderOperationIgnore(operation);
        CheckoutOrderOperation saved = checkoutMapper.lockOrderOperation(userId, path, key);
        if (saved == null) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if (!MessageDigest.isEqual(saved.getRequestDigest().getBytes(StandardCharsets.US_ASCII),
                digest.getBytes(StandardCharsets.US_ASCII))) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        if ("COMPLETED".equals(saved.getStatus())) return restore(saved.getResultJson());
        if (!"PROCESSING".equals(saved.getStatus())) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");

        Order order = queryMapper.selectOwnedOrderForUpdate(orderId, userId);
        if (order == null) throw ApiV1Exception.rejected("NOT_FOUND");
        long currentVersion = order.getVersion() == null ? 1L : order.getVersion();
        if (!legacy && currentVersion != request.getVersion().longValue()) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        if (!Objects.equals(order.getStatus(), OrderStatus.CONSIGNMENT.value())) {
            throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        }
        if (currentVersion >= Integer.MAX_VALUE
                || orderMapper.receiptOrder(orderId, userId, currentVersion) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        Order current = queryMapper.selectOwnedOrderForUpdate(orderId, userId);
        if (current == null || !Objects.equals(current.getStatus(), OrderStatus.SUCCESS.value())) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        OrderShopVO result = detailService.fromOwnedOrder(identity, current);
        try {
            if (checkoutMapper.completeOrderOperation(userId, path, key, objectMapper.writeValueAsString(result)) != 1) {
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
        } catch (ApiV1Exception ex) { throw ex; }
        catch (Exception ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        return result;
    }

    private long parseOrderId(String raw) {
        if (raw == null || !LEAF_ID.matcher(raw).matches()) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "orderId", "订单号必须为正十进制 Leaf ID 字符串");
        try { return Long.parseLong(raw); }
        catch (NumberFormatException ex) { throw ApiV1Exception.fieldError("VALIDATION_FAILED", "orderId", "订单号超出 Long 范围"); }
    }

    private OrderShopVO restore(String json) {
        try { return objectMapper.readValue(json, OrderShopVO.class); }
        catch (IOException ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
    }

    private String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception ex) { throw new IllegalStateException("SHA-256 is unavailable", ex); }
    }
}
