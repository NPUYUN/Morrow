package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.mapper.OrderMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** MySQL-backed merchant dashboard order counts. */
@Service
public class OrderDashboardService {
    @Autowired private OrderMapper orderMapper;

    public long countPendingShipment(Long shopId) {
        if (shopId == null || shopId <= 0) throw new IllegalArgumentException("shopId must be positive");
        return orderMapper.countDashboardPendingShipmentByShopId(shopId);
    }
}
