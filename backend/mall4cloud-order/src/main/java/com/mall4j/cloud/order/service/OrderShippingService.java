package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.merchant.ShipInput;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.MerchantOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import com.mall4j.cloud.order.mapper.ShippingIdempotency;
import com.mall4j.cloud.order.model.LogisticsCarrier;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderShipment;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderDetailVO;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Pattern;

@Service
public class OrderShippingService {
    @org.springframework.beans.factory.annotation.Autowired private ConsumerMessageOutbox consumerMessages;
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{16,128}$");

    private final MerchantOrderQueryMapper orderQueryMapper;
    private final OrderShippingMapper shippingMapper;
    private final OrderMapper orderMapper;
    private final CheckoutMapper checkoutMapper;
    private final MerchantOrderQueryService queryService;
    private final ObjectMapper objectMapper;
    private final PaymentRefundGuard refundGuard;
    private final AftersaleMapper aftersaleMapper;

    @Autowired
    public OrderShippingService(MerchantOrderQueryMapper orderQueryMapper, OrderShippingMapper shippingMapper,
                                OrderMapper orderMapper, CheckoutMapper checkoutMapper,
                                MerchantOrderQueryService queryService, ObjectMapper objectMapper,PaymentRefundGuard refundGuard,
                                AftersaleMapper aftersaleMapper) {
        this.orderQueryMapper = orderQueryMapper;
        this.shippingMapper = shippingMapper;
        this.orderMapper = orderMapper;
        this.checkoutMapper = checkoutMapper;
        this.queryService = queryService;
        this.objectMapper = objectMapper;
        this.refundGuard = refundGuard;
        this.aftersaleMapper = aftersaleMapper;
    }

    public OrderShippingService(MerchantOrderQueryMapper orderQueryMapper, OrderShippingMapper shippingMapper,
                                OrderMapper orderMapper, CheckoutMapper checkoutMapper,
                                MerchantOrderQueryService queryService, ObjectMapper objectMapper,PaymentRefundGuard refundGuard) {
        this(orderQueryMapper,shippingMapper,orderMapper,checkoutMapper,queryService,objectMapper,refundGuard,null);
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public MerchantOrderDetailVO ship(UserInfoInTokenBO identity, ShipInput input, String idempotencyKey) {
        long shopId = queryService.requireMerchantShop(identity);
        if (input == null || input.getVersion() == null || input.getVersion() < 1
                || input.getCarrierCode() == null || input.getCarrierCode().isBlank()
                || input.getCarrierCode().length() > 32
                || input.getTrackingNumber() == null || input.getTrackingNumber().length() < 8
                || input.getTrackingNumber().length() > 80) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "body", "请提供合法的发货字段和版本号");
        }
        if (!IDEMPOTENCY_KEY.matcher(idempotencyKey == null ? "" : idempotencyKey).matches()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "Idempotency-Key", "幂等键长度须为16至128，且仅含字母、数字、下划线或连字符");
        }
        long orderId = parseOrderId(input.getOrderId());
        String hash = digest(orderId + "\n" + input.getCarrierCode() + "\n" + input.getTrackingNumber() + "\n" + input.getVersion());

        // INSERT..ON DUPLICATE KEY plus SELECT FOR UPDATE makes replay and concurrent same-key requests serialize in MySQL.
        shippingMapper.insertIdempotency(shopId, identity.getUserId(), idempotencyKey, hash);
        ShippingIdempotency saved = shippingMapper.lockIdempotency(shopId, identity.getUserId(), idempotencyKey);
        if (saved == null) throw ApiV1Exception.rejected("PAYMENT_IN_PROGRESS");
        if (!MessageDigest.isEqual(saved.getRequestHash().getBytes(StandardCharsets.US_ASCII), hash.getBytes(StandardCharsets.US_ASCII))) {
            throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
        }
        if ("SUCCEEDED".equals(saved.getStatus())) return restore(saved.getResultJson());
        if (!"PROCESSING".equals(saved.getStatus())) throw ApiV1Exception.rejected("PAYMENT_IN_PROGRESS");

        Order order = orderQueryMapper.selectOrder(orderId, shopId);
        if (order == null) {
            if (orderQueryMapper.existsOrder(orderId)) throw ApiV1Exception.rejected("FORBIDDEN");
            throw ApiV1Exception.rejected("NOT_FOUND");
        }
        if (aftersaleMapper != null) {
            aftersaleMapper.insertFulfillmentGuard(orderId);
            if (!java.util.Objects.equals(aftersaleMapper.lockFulfillmentGuard(orderId), orderId))
                throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if (aftersaleMapper.hasBlockingAftersale(orderId)) throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
            order = orderQueryMapper.selectOrder(orderId, shopId);
            if (order == null) throw ApiV1Exception.rejected("NOT_FOUND");
        }
        if (!Integer.valueOf(OrderStatus.PADYED.value()).equals(order.getStatus())
                || !Integer.valueOf(1).equals(order.getIsPayed())
                || Integer.valueOf(3).equals(order.getDeliveryType())) {
            throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        }
        CheckoutPaymentGroupVO payment = checkoutMapper.getPaymentGroupByOrder(orderId, order.getUserId());
        if (payment != null && !"PAID".equals(payment.getStatus())) {
            throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        }
        if (payment != null && refundGuard.hasUnresolved(payment.getPaymentGroupId(), order.getUserId())) {
            throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        }
        if (shippingMapper.getShipment(orderId, shopId) != null) {
            throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        }
        if (order.getVersion() == null || !order.getVersion().equals(input.getVersion().longValue())) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }

        LogisticsCarrier carrier = shippingMapper.getCarrier(input.getCarrierCode());
        if (carrier == null || !carrier.isEnabled()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "carrierCode", "承运商未配置或已停用");
        }
        if (carrier.getMode() == null || !("TEST".equals(carrier.getMode()) || "LIVE".equals(carrier.getMode()))) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        final Pattern trackingPattern;
        try {
            if (carrier.getTrackingPattern() == null || carrier.getTrackingPattern().length() > 200) throw new IllegalArgumentException();
            trackingPattern = Pattern.compile(carrier.getTrackingPattern());
        } catch (RuntimeException ex) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        if (!trackingPattern.matcher(input.getTrackingNumber()).matches()) {
            throw ApiV1Exception.fieldError("TRACKING_INVALID", "trackingNumber", "运单号不符合该承运商的校验规则");
        }
        if (orderMapper.markShippedAtVersion(orderId, shopId, input.getVersion().longValue()) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        OrderShipment shipment = new OrderShipment();
        shipment.setOrderId(orderId); shipment.setShopId(shopId); shipment.setCarrierCode(carrier.getCarrierCode());
        shipment.setCarrierName(carrier.getName()); shipment.setTrackingNumber(input.getTrackingNumber());
        shipment.setMode(carrier.getMode());
        if (shippingMapper.insertShipment(shipment) != 1) throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
        consumerMessages.order(shipment.getOrderId(),"SHIPPED");

        MerchantOrderDetailVO result = queryService.detail(identity, Long.toString(orderId));
        try {
            String json = objectMapper.writeValueAsString(result);
            if (shippingMapper.completeIdempotency(shopId, identity.getUserId(), idempotencyKey, json) != 1) {
                throw ApiV1Exception.rejected("PAYMENT_IN_PROGRESS");
            }
        } catch (ApiV1Exception ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiV1Exception.rejected("PAYMENT_IN_PROGRESS");
        }
        return result;
    }

    private MerchantOrderDetailVO restore(String json) {
        try { return objectMapper.readValue(json, MerchantOrderDetailVO.class); }
        catch (Exception ex) { throw ApiV1Exception.rejected("PAYMENT_IN_PROGRESS"); }
    }

    private long parseOrderId(String raw) {
        if (raw == null || !raw.matches("^[1-9][0-9]{0,18}$")) throw ApiV1Exception.fieldError("VALIDATION_FAILED", "orderId", "订单号必须为正整数 Leaf ID 字符串");
        try { return Long.parseLong(raw); }
        catch (NumberFormatException ex) { throw ApiV1Exception.fieldError("VALIDATION_FAILED", "orderId", "订单号超出 Long 范围"); }
    }

    private String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception ex) { throw new IllegalStateException("SHA-256 is unavailable", ex); }
    }
}
