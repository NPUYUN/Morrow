package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.order.bo.OrderItemReviewQualificationBO;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.product.service.OrderReviewQualificationPort;
import org.springframework.stereotype.Component;

import java.util.Objects;

/** Adapter to the order-owned completed-line fact endpoint. It accepts no browser-supplied user/shop IDs. */
@Component
public class OrderFeignReviewQualificationAdapter implements OrderReviewQualificationPort {
    private final OrderFeignClient orderFeignClient;

    public OrderFeignReviewQualificationAdapter(OrderFeignClient orderFeignClient) {
        this.orderFeignClient = orderFeignClient;
    }

    @Override
    public Qualification findCompletedOwnedOrderItem(Long userId, Long orderItemId) {
        ServerResponseEntity<OrderItemReviewQualificationBO> response;
        try { response = orderFeignClient.getReviewQualification(orderItemId, userId); }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (response != null && ResponseEnum.ORDER_NOT_EXIST.value().equals(response.getCode())) {
            return null;
        }
        if (response == null || !response.isSuccess()) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        OrderItemReviewQualificationBO facts = response.getData();
        if (facts == null) return null;
        return new Qualification(facts.getOrderItemId(), facts.getUserId(), facts.getSpuId(), facts.getShopId(),
                Objects.equals(facts.getOrderStatus(), OrderStatus.SUCCESS.value()) && facts.getCompletedAt() != null);
    }
}
