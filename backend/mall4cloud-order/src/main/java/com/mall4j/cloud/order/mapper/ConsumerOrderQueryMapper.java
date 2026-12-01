package com.mall4j.cloud.order.mapper;

import com.mall4j.cloud.order.dto.app.ConsumerOrderQueryCriteria;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** Dedicated owner-scoped reads for consumer order APIs; these never consult Elasticsearch. */
public interface ConsumerOrderQueryMapper {
    long countOwnedOrders(@Param("criteria") ConsumerOrderQueryCriteria criteria);

    List<Order> selectOwnedOrderPage(@Param("criteria") ConsumerOrderQueryCriteria criteria);

    Order selectOwnedOrder(@Param("orderId") Long orderId, @Param("userId") Long userId);
    Order selectOwnedOrderForUpdate(@Param("orderId") Long orderId, @Param("userId") Long userId);

    List<OrderItem> selectOwnedOrderItems(@Param("orderIds") List<Long> orderIds,
                                          @Param("userId") Long userId);
}
