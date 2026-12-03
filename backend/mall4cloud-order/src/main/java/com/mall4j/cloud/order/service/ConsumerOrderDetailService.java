package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.util.BeanUtil;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderAddr;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.service.OrderAddrService;
import com.mall4j.cloud.order.vo.OrderAddrVO;
import com.mall4j.cloud.order.vo.OrderItemVO;
import com.mall4j.cloud.order.vo.OrderShopVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Objects;

@Service
public class ConsumerOrderDetailService {
    private final ConsumerOrderQueryService queryService;
    private final OrderAddrService addressService;
    private final OrderTransactionProjectionService projectionService;
    @org.springframework.beans.factory.annotation.Autowired
    private ConsumerOrderSnapshotService snapshotService;
    @org.springframework.beans.factory.annotation.Autowired
    private ConsumerLogisticsService logisticsService;

    public ConsumerOrderDetailService(ConsumerOrderQueryService queryService, OrderAddrService addressService,
                                      OrderTransactionProjectionService projectionService) {
        this.queryService = queryService;
        this.addressService = addressService;
        this.projectionService = projectionService;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OrderShopVO detail(UserInfoInTokenBO identity, String rawOrderId) {
        Order order = queryService.getOwnedOrder(identity, rawOrderId);
        return fromOwnedOrder(identity, order);
    }

    public OrderShopVO fromOwnedOrder(UserInfoInTokenBO identity, Order order) {
        long userId = queryService.requireConsumerUserId(identity);
        if (order == null || !Objects.equals(order.getUserId(), userId)
                || !Integer.valueOf(0).equals(order.getDeleteStatus())) throw ApiV1Exception.rejected("NOT_FOUND");
        List<OrderItem> orderItems = queryService.getOwnedOrderItems(identity, order);
        OrderShopVO detail = new OrderShopVO();
        OrderAddr address = order.getOrderAddrId() == null ? null : addressService.getByOrderAddrId(order.getOrderAddrId());
        if (address != null && !Objects.equals(address.getUserId(), userId)) address = null;
        detail.setShopId(order.getShopId()); detail.setOrderId(order.getOrderId());
        detail.setDeliveryType(order.getDeliveryType()); detail.setShopName(order.getShopName());
        detail.setCreateTime(order.getCreateTime()); detail.setStatus(order.getStatus()); detail.setIsPayed(order.getIsPayed());
        detail.setOrderAddr(BeanUtil.map(address, OrderAddrVO.class));
        detail.setPayTime(order.getPayTime()); detail.setDeliveryTime(order.getDeliveryTime());
        detail.setFinallyTime(order.getFinallyTime()); detail.setCancelTime(order.getCancelTime());
        detail.setUpdateTime(order.getUpdateTime()); detail.setOrderItems(BeanUtil.mapAsList(orderItems, OrderItemVO.class));
        detail.setTotal(order.getTotal()); detail.setTotalNum(order.getAllCount());
        projectionService.enrich(detail, order, userId);
        if (snapshotService != null) snapshotService.enrich(detail, order, userId);
        if (logisticsService != null) detail.setLogistics(logisticsService.logistics(identity, order.getOrderId().toString()));
        return detail;
    }
}
