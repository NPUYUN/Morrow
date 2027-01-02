package com.mall4j.cloud.order.mapper;

import com.mall4j.cloud.order.dto.merchant.MerchantOrderQueryCriteria;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderAddr;
import com.mall4j.cloud.order.model.OrderItem;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface MerchantOrderQueryMapper {
    long countOrders(@Param("criteria") MerchantOrderQueryCriteria criteria);
    List<Order> selectOrderPage(@Param("criteria") MerchantOrderQueryCriteria criteria);
    Order selectOrder(@Param("orderId") Long orderId, @Param("shopId") Long shopId);
    boolean existsOrder(@Param("orderId") Long orderId);
    List<OrderItem> selectItems(@Param("orderIds") List<Long> orderIds, @Param("shopId") Long shopId);
    OrderAddr selectAddressForShop(@Param("orderAddrId") Long orderAddrId, @Param("shopId") Long shopId);
    List<OrderAddr> selectAddressesForShop(@Param("orderAddrIds") List<Long> orderAddrIds, @Param("shopId") Long shopId);
    boolean addressUsedByOtherShop(@Param("orderAddrId") Long orderAddrId, @Param("shopId") Long shopId);
}
