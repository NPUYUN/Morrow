package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.order.bo.ProductOrderItemReviewStatusBO;
import com.mall4j.cloud.api.order.dto.ProductReviewStatusQueryDTO;
import com.mall4j.cloud.api.order.feign.ProductReviewStatusFeignClient;
import com.mall4j.cloud.api.vo.search.EsOrderVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.OrderItemRefundTotal;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItemSettlementSnapshot;
import com.mall4j.cloud.order.model.OrderSettlementSnapshot;
import com.mall4j.cloud.order.vo.OrderItemVO;
import com.mall4j.cloud.order.vo.OrderShopVO;
import com.mall4j.cloud.order.vo.app.ConsumerOrderSummaryVO;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderSummaryVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Builds the consumer order projection from current order and verified payment-group rows. */
@Service
public class OrderTransactionProjectionService {
    @Autowired private org.springframework.jdbc.core.JdbcTemplate exchangeJdbc;
    private static final String AFTER_SALE_UNAVAILABLE = "订单缺少可核验的行成交分摊或售后台账，暂不能计算可退额度";

    @Autowired private CheckoutMapper checkoutMapper;
    @Autowired private OrderMapper orderMapper;
    @Autowired private ProductReviewStatusFeignClient reviewStatusClient;
    @Autowired private PaymentRefundGuard refundGuard;
    @Autowired private AftersaleMapper aftersaleMapper;

    private Long exchangePoints(Order order,long user){
        if(!"POINT_EXCHANGE".equals(order.getOrderType()))return null;
        var values=exchangeJdbc.queryForList("SELECT points_used FROM morrow_exchange_order WHERE order_id=? AND user_id=?",Long.class,order.getOrderId(),user);
        if(values.size()!=1 || values.get(0)<=0)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");return values.get(0);
    }
    public void enrich(OrderShopVO target, Order order, Long userId) {
        target.setOrderType(order.getOrderType());target.setExchangePoints(exchangePoints(order,userId));
        CheckoutPaymentGroupVO group = checkoutMapper.getPaymentGroupByOrder(order.getOrderId(), userId);
        Projection projection = project(order, userId, group);
        target.setOrderId(order.getOrderId());
        target.setVersion(order.getVersion() == null ? 1L : order.getVersion());
        target.setActualTotal(projection.actualTotal());
        target.setPaymentGroupId(projection.paymentGroupId());
        target.setAvailableActions(projection.availableActions());
        target.setPaymentUnavailableReason(projection.paymentUnavailableReason());
        target.setActualTotalUnavailableReason(projection.actualTotalUnavailableReason());
        enrichConsumerItems(target.getOrderItems(), order, userId, group);
        summarizeAfterSale(target, target.getOrderItems());
        target.setAvailableActions(consumerActions(order, projection.availableActions(), target.getOrderItems()));
    }

    public void enrich(ConsumerOrderSummaryVO target, Order order, Long userId) {
        target.setOrderType(order.getOrderType());target.setExchangePoints(exchangePoints(order,userId));
        CheckoutPaymentGroupVO group = checkoutMapper.getPaymentGroupByOrder(order.getOrderId(), userId);
        Projection projection = project(order, userId, group);
        target.setPaymentGroupId(projection.paymentGroupId());
        target.setActualTotal(projection.actualTotal());
        target.setActualTotalUnavailableReason(projection.actualTotalUnavailableReason());
        target.setAvailableActions(projection.availableActions());
        target.setPaymentUnavailableReason(projection.paymentUnavailableReason());
        enrichConsumerItems(target.getOrderItems(), order, userId, group);
        summarizeAfterSale(target, target.getOrderItems());
        target.setAvailableActions(consumerActions(order, projection.availableActions(), target.getOrderItems()));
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
        if (aftersaleMapper.hasBlockingAftersaleSnapshot(order.getOrderId())) return List.of();
        if (group != null && refundGuard.hasUnresolved(group.getPaymentGroupId(), userId)) return List.of();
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
        } else if (Objects.equals(order.getStatus(), OrderStatus.PADYED.value())
                && Integer.valueOf(1).equals(order.getIsPayed()) && group!=null
                && "PAID".equals(group.getStatus()) && group.getSettlementAttemptId()!=null) {
            actions.add("CANCEL_PAID");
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

    private void enrichConsumerItems(List<OrderItemVO> items, Order order, Long userId,
                                     CheckoutPaymentGroupVO group) {
        if (items == null || items.isEmpty()) return;
        List<Long> itemIds = items.stream().map(OrderItemVO::getOrderItemId).filter(Objects::nonNull).distinct().toList();
        OrderSettlementSnapshot orderSnapshot = checkoutMapper.getOrderSettlementSnapshot(order.getOrderId(), userId);
        List<OrderItemSettlementSnapshot> allocations = itemIds.isEmpty() ? List.of()
                : checkoutMapper.getOrderItemSettlementSnapshots(order.getOrderId(), userId);
        Map<Long, OrderItemSettlementSnapshot> byItemId = new HashMap<>();
        if (allocations != null) allocations.forEach(allocation -> byItemId.put(allocation.getOrderItemId(), allocation));

        List<OrderItemRefundTotal> refundTotals = itemIds.isEmpty() ? List.of()
                : checkoutMapper.getOrderItemRefundTotals(itemIds, userId);
        Map<Long, OrderItemRefundTotal> refundsByItem = new HashMap<>();
        if (refundTotals != null) refundTotals.forEach(row -> refundsByItem.put(row.getOrderItemId(), row));

        boolean settled = isSettlementVerified(orderSnapshot, group, items, byItemId, order, userId);
        for (OrderItemVO item : items) {
            item.setAfterSaleEligible(false);
            item.setPaidGoodsFee(null);
            item.setRefundedFee(null);
            item.setRefundedQuantity(null);
            item.setRefundableFee(null);
            item.setRefundableQuantity(null);
            item.setAfterSaleUnavailableReason(AFTER_SALE_UNAVAILABLE);
            item.setReviewable(false);
            item.setAppendReviewable(false);
            item.setReviewEligibilityUnavailableReason("评价状态批量查询尚未接入或当前不可用");
            if (!settled || item.getOrderItemId() == null) continue;
            OrderItemSettlementSnapshot allocation = byItemId.get(item.getOrderItemId());
            if (allocation == null || allocation.getPaidGoodsFee() == null || allocation.getQuantity() == null
                    || !allocation.getQuantity().equals(item.getCount())) continue;
            OrderItemRefundTotal refund = refundsByItem.get(item.getOrderItemId());
            long refundedFee = refund == null || refund.getRefundedFee() == null ? 0L : refund.getRefundedFee();
            int refundedQuantity = refund == null || refund.getRefundedQuantity() == null ? 0 : refund.getRefundedQuantity();
            long reservedFee = refund == null || refund.getReservedFee() == null ? 0L : refund.getReservedFee();
            int reservedQuantity = refund == null || refund.getReservedQuantity() == null ? 0 : refund.getReservedQuantity();
            if (refundedFee < 0 || reservedFee < 0 || refundedQuantity < 0 || reservedQuantity < 0) continue;
            long refundableFee;
            int refundableQuantity;
            try {
                refundableFee = Math.subtractExact(allocation.getPaidGoodsFee(), Math.addExact(refundedFee, reservedFee));
                refundableQuantity = Math.subtractExact(item.getCount(), Math.addExact(refundedQuantity, reservedQuantity));
            } catch (ArithmeticException invalidLedger) {
                continue;
            }
            if (refundableFee < 0 || refundableQuantity < 0) continue;
            item.setPaidGoodsFee(allocation.getPaidGoodsFee());
            item.setRefundedFee(refundedFee);
            item.setRefundedQuantity(refundedQuantity);
            item.setRefundableFee(refundableFee);
            item.setRefundableQuantity(refundableQuantity);
            boolean stateAllowsAfterSale = Objects.equals(order.getStatus(), OrderStatus.PADYED.value())
                    || Objects.equals(order.getStatus(), OrderStatus.CONSIGNMENT.value())
                    || Objects.equals(order.getStatus(), OrderStatus.SUCCESS.value());
            item.setAfterSaleEligible(stateAllowsAfterSale && refundableQuantity > 0 && (refundableFee > 0 || allocation.getPaidGoodsFee()==0));
            item.setAfterSaleUnavailableReason(item.getAfterSaleEligible() ? null
                    : refundableQuantity == 0 ? "该明细数量已全部退款或被在途申请占用"
                    : "当前订单状态或明细金额不支持新增现金退款");
        }
        enrichReviewStatus(items, order, userId);
    }

    private boolean isSettlementVerified(OrderSettlementSnapshot snapshot, CheckoutPaymentGroupVO group,
                                         List<OrderItemVO> items, Map<Long, OrderItemSettlementSnapshot> byItemId,
                                         Order order, Long userId) {
        if (!Integer.valueOf(1).equals(order.getIsPayed()) || snapshot == null || group == null || !"PAID".equals(group.getStatus())
                || group.getSettlementAttemptId() == null || group.getOrderPayableFee() == null
                || snapshot.getGoodsFee() == null || snapshot.getDiscountFee() == null || snapshot.getPointsFee() == null
                || snapshot.getFreightFee() == null || snapshot.getPayableFee() == null
                || snapshot.getGoodsFee() < 0 || snapshot.getDiscountFee() < 0 || snapshot.getPointsFee() < 0
                || snapshot.getFreightFee() < 0 || snapshot.getPayableFee() < 0
                || snapshot.getDiscountFee() > snapshot.getGoodsFee()
                || snapshot.getPointsFee() > snapshot.getGoodsFee() - snapshot.getDiscountFee()
                || snapshot.getQuoteId() == null || !OrderSettlementSources.trusted(snapshot.getSource())
                || !Objects.equals(snapshot.getOrderId(), order.getOrderId())
                || !Objects.equals(snapshot.getUserId(), userId) || !Objects.equals(snapshot.getShopId(), order.getShopId())
                || !Objects.equals(snapshot.getPayableFee(), group.getOrderPayableFee())
                || byItemId.size() != items.stream().map(OrderItemVO::getOrderItemId).filter(Objects::nonNull).distinct().count()) {
            return false;
        }
        try {
            long paidGoods = byItemId.values().stream().map(OrderItemSettlementSnapshot::getPaidGoodsFee)
                    .filter(Objects::nonNull).mapToLong(Long::longValue).reduce(0L, Math::addExact);
            long grossGoods = byItemId.values().stream().map(OrderItemSettlementSnapshot::getGrossGoodsFee)
                    .filter(Objects::nonNull).mapToLong(Long::longValue).reduce(0L, Math::addExact);
            boolean exactLines = items.stream().allMatch(item -> {
                OrderItemSettlementSnapshot row = byItemId.get(item.getOrderItemId());
                return row != null && Objects.equals(row.getOrderId(), order.getOrderId())
                        && Objects.equals(row.getUserId(), userId) && Objects.equals(row.getShopId(), order.getShopId())
                        && row.getGrossGoodsFee() != null && row.getGrossGoodsFee() >= 0
                        && row.getPaidGoodsFee() != null && row.getPaidGoodsFee() >= 0
                        && Objects.equals(row.getQuantity(), item.getCount())
                        && OrderSettlementSources.trusted(row.getSource())
                        && Objects.equals(snapshot.getQuoteId(), row.getQuoteId());
            });
            return exactLines && snapshot.getGoodsFee() == grossGoods
                    && paidGoods == snapshot.getGoodsFee() - snapshot.getDiscountFee() - snapshot.getPointsFee()
                    && Math.addExact(paidGoods, snapshot.getFreightFee()) == group.getOrderPayableFee();
        } catch (ArithmeticException ex) {
            return false;
        }
    }

    private void enrichReviewStatus(List<OrderItemVO> items, Order order, Long userId) {
        if (!Integer.valueOf(1).equals(order.getIsPayed())
                || !Objects.equals(order.getStatus(), OrderStatus.SUCCESS.value()) || order.getFinallyTime() == null) return;
        List<Long> ids = items.stream().map(OrderItemVO::getOrderItemId).filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return;
        try {
            Map<Long, ProductOrderItemReviewStatusBO> states = new HashMap<>();
            for (int offset = 0; offset < ids.size(); offset += 100) {
                ProductReviewStatusQueryDTO request = new ProductReviewStatusQueryDTO();
                request.setUserId(userId); request.setOrderItemIds(ids.subList(offset, Math.min(offset + 100, ids.size())));
                var response = reviewStatusClient.getOrderItemReviewStatuses(request);
                if (response == null || !response.isSuccess() || response.getData() == null) {
                    throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                }
                response.getData().forEach(state -> {
                    if (state != null && state.getOrderItemId() != null) states.put(state.getOrderItemId(), state);
                });
            }
            if (!states.keySet().containsAll(ids)) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            for (OrderItemVO item : items) {
                ProductOrderItemReviewStatusBO state = states.get(item.getOrderItemId());
                if (state == null || state.getHasPrimaryReview() == null || state.getHasAppendReview() == null) {
                    throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                }
                boolean reviewed = state.getHasPrimaryReview();
                item.setReviewable(!reviewed);
                long appendDeadline = state.getPrimaryReviewCreatedAt() == null ? 0
                        : state.getPrimaryReviewCreatedAt().getTime() + 30L * 24 * 60 * 60 * 1000;
                item.setAppendReviewable(reviewed && !state.getHasAppendReview()
                        && appendDeadline >= System.currentTimeMillis());
                item.setReviewEligibilityUnavailableReason(null);
            }
        } catch (RuntimeException ex) {
            // A completed order cannot truthfully advertise review actions without product-owned state.
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
    }

    private void summarizeAfterSale(OrderShopVO target, List<OrderItemVO> items) {
        summarizeAfterSale(new AfterSaleSummaryTarget() {
            public void eligible(boolean value) { target.setAfterSaleEligible(value); }
            public void fee(Long value) { target.setRefundableFee(value); }
            public void quantity(Integer value) { target.setRefundableQuantity(value); }
            public void reason(String value) { target.setAfterSaleUnavailableReason(value); }
        }, items);
    }

    private void summarizeAfterSale(ConsumerOrderSummaryVO target, List<OrderItemVO> items) {
        summarizeAfterSale(new AfterSaleSummaryTarget() {
            public void eligible(boolean value) { target.setAfterSaleEligible(value); }
            public void fee(Long value) { target.setRefundableFee(value); }
            public void quantity(Integer value) { target.setRefundableQuantity(value); }
            public void reason(String value) { target.setAfterSaleUnavailableReason(value); }
        }, items);
    }

    private void summarizeAfterSale(AfterSaleSummaryTarget target, List<OrderItemVO> items) {
        if (items == null || items.isEmpty() || items.stream().anyMatch(item -> item.getRefundableFee() == null
                || item.getRefundableQuantity() == null)) {
            target.eligible(false); target.fee(null); target.quantity(null); target.reason(AFTER_SALE_UNAVAILABLE); return;
        }
        long fee = items.stream().mapToLong(item -> item.getRefundableFee() == null ? 0 : item.getRefundableFee()).sum();
        int quantity = items.stream().mapToInt(item -> item.getRefundableQuantity() == null ? 0 : item.getRefundableQuantity()).sum();
        boolean eligible = items.stream().anyMatch(item -> Boolean.TRUE.equals(item.getAfterSaleEligible()));
        target.fee(fee); target.quantity(quantity); target.eligible(eligible);
        target.reason(eligible ? null : "订单状态或明细没有可申请售后的剩余金额与数量");
    }

    private List<String> consumerActions(Order order, List<String> projected, List<OrderItemVO> items) {
        List<String> actions = new ArrayList<>(projected == null ? List.of() : projected);
        boolean terminal = Objects.equals(order.getStatus(), OrderStatus.SUCCESS.value())
                || Objects.equals(order.getStatus(), OrderStatus.CLOSE.value());
        if (terminal && !aftersaleMapper.hasBlockingAftersaleSnapshot(order.getOrderId())) actions.add("DELETE_RECORD");
        if (items == null || items.isEmpty()) return List.copyOf(actions);
        if (items.stream().anyMatch(item -> Boolean.TRUE.equals(item.getAfterSaleEligible()))) {
            actions.add("APPLY_AFTERSALE");
        }
        if (items.stream().anyMatch(item -> Boolean.TRUE.equals(item.getReviewable()))) actions.add("REVIEW");
        if (items.stream().anyMatch(item -> Boolean.TRUE.equals(item.getAppendReviewable()))) actions.add("APPEND_REVIEW");
        return actions.stream().distinct().toList();
    }

    private interface AfterSaleSummaryTarget {
        void eligible(boolean value);
        void fee(Long value);
        void quantity(Integer value);
        void reason(String value);
    }

    private record Projection(String paymentGroupId, Long actualTotal, List<String> availableActions,
                              String paymentUnavailableReason, String actualTotalUnavailableReason) { }
}
