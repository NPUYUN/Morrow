package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.vo.search.EsOrderVO;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.vo.OrderItemVO;
import com.mall4j.cloud.order.vo.OrderShopVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderSummaryVO;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderSummaryVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Builds the consumer order projection from current order and verified payment-group rows. */
@Service
public class OrderTransactionProjectionService {
    private static final String AFTER_SALE_UNAVAILABLE = "售后台账尚未接入，暂不能计算可退额度或开放售后申请";

    @Autowired private CheckoutMapper checkoutMapper;
    @Autowired private OrderMapper orderMapper;

    public void enrich(OrderShopVO target, Order order, Long userId) {
        Projection projection = project(order, userId);
        target.setOrderId(order.getOrderId());
        target.setVersion(order.getVersion() == null ? 1L : order.getVersion());
        target.setActualTotal(projection.actualTotal());
        target.setPaymentGroupId(projection.paymentGroupId());
        target.setAvailableActions(projection.availableActions());
        target.setPaymentUnavailableReason(projection.paymentUnavailableReason());
        target.setActualTotalUnavailableReason(projection.actualTotalUnavailableReason());
        target.setAfterSaleEligible(false);
        target.setRefundableFee(null);
        target.setRefundableQuantity(null);
        target.setAfterSaleUnavailableReason(AFTER_SALE_UNAVAILABLE);
        if (target.getOrderItems() != null) {
            for (OrderItemVO item : target.getOrderItems()) {
                item.setAfterSaleEligible(false);
                item.setRefundableFee(null);
                item.setRefundableQuantity(null);
                item.setAfterSaleUnavailableReason(AFTER_SALE_UNAVAILABLE);
            }
        }
    }

    public void enrich(ConsumerOrderSummaryVO target, Order order, Long userId) {
        Projection projection = project(order, userId);
        target.setPaymentGroupId(projection.paymentGroupId());
        target.setActualTotal(projection.actualTotal());
        target.setActualTotalUnavailableReason(projection.actualTotalUnavailableReason());
        target.setAvailableActions(projection.availableActions());
        target.setPaymentUnavailableReason(projection.paymentUnavailableReason());
        target.setAfterSaleEligible(false);
        target.setRefundableFee(null);
        target.setRefundableQuantity(null);
        target.setAfterSaleUnavailableReason(AFTER_SALE_UNAVAILABLE);
        if (target.getOrderItems() != null) {
            for (OrderItemVO item : target.getOrderItems()) {
                item.setAfterSaleEligible(false);
                item.setRefundableFee(null);
                item.setRefundableQuantity(null);
                item.setAfterSaleUnavailableReason(AFTER_SALE_UNAVAILABLE);
            }
        }
    }

    public void enrich(MerchantOrderSummaryVO target, Order order, Long userId) {
        Projection projection = project(order, userId, checkoutMapper.getPaymentGroupByOrder(order.getOrderId(), userId));
        target.setPaymentGroupId(projection.paymentGroupId());
        target.setActualTotal(projection.actualTotal());
        target.setActualTotalUnavailableReason(projection.actualTotalUnavailableReason());
        target.setAvailableActions(projection.availableActions());
        target.setPaymentUnavailableReason(projection.paymentUnavailableReason());
        target.setAfterSaleEligible(false);
        target.setRefundableFee(null);
        target.setRefundableQuantity(null);
        target.setAfterSaleUnavailableReason(AFTER_SALE_UNAVAILABLE);
        if (target.getOrderItems() != null) {
            target.getOrderItems().forEach(item -> {
                item.setAfterSaleEligible(false);
                item.setRefundableFee(null);
                item.setRefundableQuantity(null);
                item.setAfterSaleUnavailableReason(AFTER_SALE_UNAVAILABLE);
            });
        }
    }

    /** Merchant actions share the verified payment group used for actualTotal. */
    public void enrichMerchant(MerchantOrderSummaryVO target, Order order, Long userId, boolean shipmentExists) {
        CheckoutPaymentGroupVO group = checkoutMapper.getPaymentGroupByOrder(order.getOrderId(), userId);
        Projection projection = project(order, userId, group);
        target.setPaymentGroupId(projection.paymentGroupId());
        target.setActualTotal(projection.actualTotal());
        target.setActualTotalUnavailableReason(projection.actualTotalUnavailableReason());
        target.setPaymentUnavailableReason(projection.paymentUnavailableReason());
        target.setAfterSaleEligible(false);
        target.setRefundableFee(null);
        target.setRefundableQuantity(null);
        target.setAfterSaleUnavailableReason(AFTER_SALE_UNAVAILABLE);
        if (target.getOrderItems() != null) target.getOrderItems().forEach(item -> {
            item.setAfterSaleEligible(false); item.setRefundableFee(null); item.setRefundableQuantity(null);
            item.setAfterSaleUnavailableReason(AFTER_SALE_UNAVAILABLE);
        });
        target.setAvailableActions(merchantActions(order, userId, group, shipmentExists));
    }

    private List<String> merchantActions(Order order, Long userId, CheckoutPaymentGroupVO group, boolean shipmentExists) {
        if (shipmentExists) return List.of("VIEW_LOGISTICS");
        if (!Objects.equals(order.getStatus(), OrderStatus.PADYED.value())
                || !Objects.equals(order.getIsPayed(), 1)
                || Objects.equals(order.getDeliveryType(), 3)) return List.of();
        // A missing group is supported for paid legacy orders. If a group exists,
        // it must be authoritatively PAID before the merchant can ship.
        if (group != null && !"PAID".equals(group.getStatus())) return List.of();
        if (group != null && checkoutMapper.hasUnresolvedRefundIntent(group.getPaymentGroupId(), userId)) return List.of();
        return List.of("SHIP");
    }

    public void enrich(EsOrderVO target, Long userId) {
        Order order = target.getOrderId() == null ? null
                : orderMapper.getOrderByOrderIdAndUserId(target.getOrderId(), userId);
        if (order == null) {
            target.setActualTotal(null);
            target.setVersion(null);
            target.setPaymentGroupId(null);
            target.setAvailableActions(List.of());
            target.setPaymentUnavailableReason("订单已不存在或当前账号无权读取");
            target.setActualTotalUnavailableReason("订单支付快照不可读取");
            setAfterSaleUnavailable(target);
            return;
        }
        Projection projection = project(order, userId);
        target.setActualTotal(projection.actualTotal());
        target.setVersion(order.getVersion() == null ? 1L : order.getVersion());
        target.setPaymentGroupId(projection.paymentGroupId());
        target.setAvailableActions(projection.availableActions());
        target.setPaymentUnavailableReason(projection.paymentUnavailableReason());
        target.setActualTotalUnavailableReason(projection.actualTotalUnavailableReason());
        setAfterSaleUnavailable(target);
    }

    private Projection project(Order order, Long userId) {
        CheckoutPaymentGroupVO group = checkoutMapper.getPaymentGroupByOrder(order.getOrderId(), userId);
        return project(order, userId, group);
    }

    private Projection project(Order order, Long userId, CheckoutPaymentGroupVO group) {
        long now = Instant.now().toEpochMilli();
        boolean unpaid = Objects.equals(order.getStatus(), OrderStatus.UNPAY.value())
                && !Objects.equals(order.getIsPayed(), 1);
        String paymentGroupId = null;
        String paymentUnavailableReason = null;
        Long actualTotal = null;
        String actualTotalUnavailableReason = null;
        boolean payable = false;
        boolean canCancel = unpaid;

        if (group != null) {
            String state = group.getStatus();
            boolean beforeDeadline = group.getExpiresAtEpochMs() != null && group.getExpiresAtEpochMs() > now;
            if ("OPEN".equals(state) && beforeDeadline) {
                paymentGroupId = group.getPaymentGroupId();
                payable = unpaid;
                if (!unpaid) paymentUnavailableReason = "订单状态已变化，不能继续付款";
            } else if ("FROZEN".equals(state)) {
                paymentGroupId = group.getPaymentGroupId();
                paymentUnavailableReason = "支付组正在核验旧支付结果，暂不能继续付款";
                canCancel = false;
            } else if ("PAID".equals(state)) {
                paymentGroupId = group.getPaymentGroupId();
                canCancel = false;
                if (group.getSettlementAttemptId() != null && group.getOrderPayableFee() != null
                        && group.getOrderPayableFee() >= 0) {
                    actualTotal = group.getOrderPayableFee();
                } else {
                    actualTotalUnavailableReason = "支付已确认，但没有该子订单的权威实付分摊快照";
                }
            } else if ("OPEN".equals(state) && !beforeDeadline) {
                paymentUnavailableReason = "支付期限已过，不能继续付款";
            } else {
                paymentUnavailableReason = "当前支付组已关闭或被替换，不能继续付款";
                canCancel = false;
            }
        } else if (unpaid) {
            paymentUnavailableReason = "历史订单没有有效支付组，不能通过新收银台继续付款";
        }

        if (actualTotal == null && actualTotalUnavailableReason == null) {
            actualTotalUnavailableReason = unpaid ? "订单尚未支付" : "历史订单缺少可核验的实付分摊快照";
        }

        List<String> actions = new ArrayList<>();
        if (unpaid && canCancel) {
            if (payable) actions.add("PAY");
            actions.add("CANCEL_UNPAID");
        } else if (Objects.equals(order.getStatus(), OrderStatus.CONSIGNMENT.value())) {
            actions.add("CONFIRM_RECEIPT");
            actions.add("VIEW_LOGISTICS");
        } else if (Objects.equals(order.getStatus(), OrderStatus.SUCCESS.value())) {
            actions.add("VIEW_LOGISTICS");
        }
        return new Projection(paymentGroupId, actualTotal, List.copyOf(actions), paymentUnavailableReason,
                actualTotalUnavailableReason);
    }

    private void setAfterSaleUnavailable(EsOrderVO target) {
        target.setAfterSaleEligible(false);
        target.setRefundableFee(null);
        target.setRefundableQuantity(null);
        target.setAfterSaleUnavailableReason(AFTER_SALE_UNAVAILABLE);
    }

    private record Projection(String paymentGroupId, Long actualTotal, List<String> availableActions,
                              String paymentUnavailableReason, String actualTotalUnavailableReason) { }
}
