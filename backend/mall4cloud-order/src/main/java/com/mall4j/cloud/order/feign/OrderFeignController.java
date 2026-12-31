package com.mall4j.cloud.order.feign;

import cn.hutool.core.collection.CollectionUtil;
import com.mall4j.cloud.api.order.bo.EsOrderBO;
import com.mall4j.cloud.api.order.bo.OrderSimpleAmountInfoBO;
import com.mall4j.cloud.api.order.bo.OrderItemReviewQualificationBO;
import com.mall4j.cloud.api.order.bo.OrderStatusBO;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.dto.CheckoutPaymentGroupStateDTO;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.feign.OrderDashboardFeignClient;
import com.mall4j.cloud.api.order.vo.OrderAmountVO;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.order.vo.DashboardOrderCountsVO;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.service.OrderService;
import com.mall4j.cloud.order.service.OrderDashboardService;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

/**
 * @author FrozenWatermelon
 * @date 2020/12/25
 */
@RestController
public class OrderFeignController implements OrderFeignClient, OrderDashboardFeignClient {


    @Autowired
    private OrderService orderService;
    @Autowired
    private com.mall4j.cloud.order.service.MarketingSettlementService marketingSettlementService;

    @Autowired
    private CheckoutMapper checkoutMapper;

    @Autowired
    private OrderDashboardService orderDashboardService;

    @Override
    public ServerResponseEntity<DashboardOrderCountsVO> getMerchantDashboardOrderCounts(Long shopId) {
        DashboardOrderCountsVO counts = new DashboardOrderCountsVO();
        counts.setPendingOrders(orderDashboardService.countPendingShipment(shopId));
        return ServerResponseEntity.success(counts);
    }

    @Override
    public ServerResponseEntity<OrderAmountVO> getOrdersAmountAndIfNoCancel(List<Long> orderIds) {
        List<OrderStatusBO> orderStatus = orderService.getOrdersStatus(orderIds);
        if (CollectionUtil.isEmpty(orderStatus)) {
            return ServerResponseEntity.fail(ResponseEnum.ORDER_NOT_EXIST);
        }

        for (OrderStatusBO statusBO : orderStatus) {
            // 订单已关闭
            if (statusBO.getStatus() == null || Objects.equals(statusBO.getStatus(), OrderStatus.CLOSE.value())) {
                return ServerResponseEntity.fail(ResponseEnum.ORDER_EXPIRED);
            }
        }

        OrderAmountVO orderAmountVO = orderService.getOrdersActualAmount(orderIds);
        return ServerResponseEntity.success(orderAmountVO);
    }

    @Override
    public ServerResponseEntity<List<OrderStatusBO>> getOrdersStatus(List<Long> orderIds) {
        List<OrderStatusBO> orderStatusList = orderService.getOrdersStatus(orderIds);
        return ServerResponseEntity.success(orderStatusList);
    }

    @Override
    public ServerResponseEntity<List<OrderSimpleAmountInfoBO>> getOrdersSimpleAmountInfo(List<Long> orderIds) {
        return ServerResponseEntity.success(orderService.getOrdersSimpleAmountInfo(orderIds));
    }

    @Override
    public ServerResponseEntity<EsOrderBO> getEsOrder(Long orderId) {
        EsOrderBO esOrderBO = orderService.getEsOrder(orderId);
        return ServerResponseEntity.success(esOrderBO);
    }

    @Override
    public ServerResponseEntity<Void> updateOrderState(List<Long> orderIds) {
        marketingSettlementService.confirmPaid(orderIds);
        orderService.updateByToPaySuccess(orderIds);
        return ServerResponseEntity.success();
    }

    @Override
    public ServerResponseEntity<OrderItemReviewQualificationBO> getReviewQualification(Long orderItemId, Long userId) {
        if (orderItemId == null || orderItemId <= 0 || userId == null || userId <= 0) {
            return ServerResponseEntity.fail(ResponseEnum.ORDER_NOT_EXIST);
        }
        OrderItemReviewQualificationBO facts = orderService.getReviewQualification(orderItemId, userId);
        return facts == null ? ServerResponseEntity.fail(ResponseEnum.ORDER_NOT_EXIST)
                : ServerResponseEntity.success(facts);
    }

    @Override
    public ServerResponseEntity<CheckoutPaymentGroupVO> getCheckoutPaymentGroup(String paymentGroupId) {
        CheckoutPaymentGroupVO group = checkoutMapper.getPaymentGroup(paymentGroupId);
        if (group == null) return ServerResponseEntity.fail(ResponseEnum.ORDER_NOT_EXIST);
        group.setOrderIds(checkoutMapper.getPaymentGroupOrderIds(paymentGroupId));
        return ServerResponseEntity.success(group);
    }

    @Override
    public ServerResponseEntity<CheckoutPaymentGroupVO> getCheckoutPaymentGroupByOrder(Long orderId, Long userId) {
        CheckoutPaymentGroupVO group = checkoutMapper.getPaymentGroupByOrder(orderId, userId);
        if (group == null) return ServerResponseEntity.fail(ResponseEnum.ORDER_NOT_EXIST);
        group.setOrderIds(checkoutMapper.getPaymentGroupOrderIds(group.getPaymentGroupId()));
        return ServerResponseEntity.success(group);
    }

    @Override
    public ServerResponseEntity<CheckoutPaymentGroupVO> transitionCheckoutPaymentGroup(CheckoutPaymentGroupStateDTO state) {
        CheckoutPaymentGroupVO existing = checkoutMapper.getPaymentGroup(state.getPaymentGroupId());
        if (existing == null || !Objects.equals(existing.getUserId(), state.getUserId())) {
            return ServerResponseEntity.fail(ResponseEnum.ORDER_NOT_EXIST);
        }
        if (!Objects.equals(existing.getStatus(), state.getNextStatus())) {
            int changed = checkoutMapper.transitionPaymentGroup(state.getPaymentGroupId(), state.getUserId(),
                    state.getExpectedStatus(), state.getNextStatus(), state.getPaymentAttemptId());
            if (changed == 0) {
                existing = checkoutMapper.getPaymentGroup(state.getPaymentGroupId());
                if (existing == null || !Objects.equals(existing.getStatus(), state.getNextStatus())) {
                    return ServerResponseEntity.fail(ResponseEnum.DATA_ERROR);
                }
            }
        }
        existing = checkoutMapper.getPaymentGroup(state.getPaymentGroupId());
        existing.setOrderIds(checkoutMapper.getPaymentGroupOrderIds(state.getPaymentGroupId()));
        return ServerResponseEntity.success(existing);
    }
}
