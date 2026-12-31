package com.mall4j.cloud.order.service.impl;

import cn.hutool.core.collection.CollectionUtil;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.order.bo.EsOrderBO;
import com.mall4j.cloud.api.order.bo.OrderSimpleAmountInfoBO;
import com.mall4j.cloud.api.order.bo.OrderStatusBO;
import com.mall4j.cloud.api.order.bo.OrderItemReviewQualificationBO;
import com.mall4j.cloud.api.order.constant.DeliveryType;
import com.mall4j.cloud.api.order.constant.OrderStatus;
import com.mall4j.cloud.api.order.dto.DeliveryOrderDTO;
import com.mall4j.cloud.api.order.vo.OrderAmountVO;
import com.mall4j.cloud.api.product.dto.SkuStockLockDTO;
import com.mall4j.cloud.api.product.feign.ShopCartFeignClient;
import com.mall4j.cloud.api.product.feign.SkuStockLockFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.order.vo.ShopCartOrderMergerVO;
import com.mall4j.cloud.common.order.vo.ShopCartOrderVO;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.rocketmq.config.RocketMqConstant;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.bo.SubmitOrderPayAmountInfoBO;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderAddr;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.service.OrderAddrService;
import com.mall4j.cloud.order.service.OrderItemService;
import com.mall4j.cloud.order.service.OrderService;
import com.mall4j.cloud.order.service.CartCleanupPolicy;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import com.mall4j.cloud.order.vo.OrderCountVO;
import com.mall4j.cloud.order.vo.OrderVO;
import io.seata.spring.annotation.GlobalTransactional;
import io.seata.core.context.RootContext;
import io.seata.tm.api.transaction.TransactionHookAdapter;
import io.seata.tm.api.transaction.TransactionHookManager;
import com.mall4j.cloud.common.util.BeanUtil;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.support.GenericMessage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Objects;

/**
 * 订单信息
 *
 * @author FrozenWatermelon
 * @date 2020-12-05 14:13:50
 */
@Service
public class OrderServiceImpl implements OrderService {
    @Autowired private com.mall4j.cloud.order.service.CommercialSettlementService commercialSettlement;
    @org.springframework.beans.factory.annotation.Autowired private com.mall4j.cloud.order.service.ConsumerMessageOutbox consumerMessages;
    private static final Logger log = LoggerFactory.getLogger(OrderServiceImpl.class);


    @Autowired
    private OrderMapper orderMapper;
    @Autowired
    private AftersaleMapper aftersaleMapper;
    @Autowired
    private OrderItemService orderItemService;
    @Autowired
    private SegmentFeignClient segmentFeignClient;
    @Autowired
    private SkuStockLockFeignClient skuStockLockFeignClient;

    @Autowired
    private ShopCartFeignClient shopCartFeignClient;
    @Autowired
    private RocketMQTemplate stockMqTemplate;
    @Autowired
    private RocketMQTemplate orderCancelTemplate;
    @Autowired
    private OrderAddrService orderAddrService;

    @Override
    public void update(Order order) {
        orderMapper.update(order);
    }

    @Override
    public void deleteById(Long orderId) {
        orderMapper.deleteById(orderId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @GlobalTransactional(rollbackFor = Exception.class)
    public List<Long>  submit(Long userId, ShopCartOrderMergerVO mergerOrder) {
        try {
            return submit(userId, mergerOrder, CartCleanupPolicy.DELETE_PURCHASED_ITEMS);
        } catch (CheckoutException rejection) {
            if ("OUT_OF_STOCK".equals(rejection.getReason())) {
                throw new Mall4cloudException(ResponseEnum.NOT_STOCK);
            }
            throw rejection;
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @GlobalTransactional(rollbackFor = Exception.class)
    public List<Long> submit(Long userId, ShopCartOrderMergerVO mergerOrder, CartCleanupPolicy cartCleanupPolicy) {
        List<Order> orders = saveOrder(userId, mergerOrder, cartCleanupPolicy);
        List<Long> orderIds = new ArrayList<>();
        List<SkuStockLockDTO> skuStockLocks = new ArrayList<>();
        for (Order order : orders) {
            orderIds.add(order.getOrderId());
            List<OrderItem> orderItems = order.getOrderItems();
            for (OrderItem orderItem : orderItems) {
                skuStockLocks.add(new SkuStockLockDTO(orderItem.getSpuId(), orderItem.getSkuId(), orderItem.getOrderId(), orderItem.getCount()));
            }
        }
        // 锁定库存
        ServerResponseEntity<Void> lockStockResponse = skuStockLockFeignClient.lock(skuStockLocks);
        // 锁定不成，抛异常，让回滚订单
        if (lockStockResponse == null) {
            throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        }
        if (!lockStockResponse.isSuccess()) {
            // Preserve the authoritative stock rejection across the Seata invocation wrapper.
            // Checkout can then persist FAILED instead of leaving a known rejection PROCESSING.
            if (Objects.equals(ResponseEnum.NOT_STOCK.value(), lockStockResponse.getCode())) {
                throw new CheckoutException("OUT_OF_STOCK", "商品可售库存不足，请重新确认");
            }
            throw new Mall4cloudException(lockStockResponse.getMsg());
        }
        // 发送消息，如果三十分钟后没有支付，则取消订单
        SendStatus sendStatus = orderCancelTemplate.syncSend(RocketMqConstant.ORDER_CANCEL_TOPIC, new GenericMessage<>(orderIds), RocketMqConstant.TIMEOUT, RocketMqConstant.CANCEL_ORDER_DELAY_LEVEL).getSendStatus();
        if (!Objects.equals(sendStatus,SendStatus.SEND_OK)) {
            // 消息发不出去就抛异常，发的出去无所谓
            throw new Mall4cloudException(ResponseEnum.EXCEPTION);
        }
        return orderIds;
    }


    @Override
    public List<OrderStatusBO> getOrdersStatus(List<Long> orderIds) {
        List<OrderStatusBO> orderStatusList = orderMapper.getOrdersStatus(orderIds);
        for (Long orderId : orderIds) {
            boolean hasOrderId = false;
            for (OrderStatusBO orderStatusBO : orderStatusList) {
                if (Objects.equals(orderStatusBO.getOrderId(), orderId)) {
                    hasOrderId = true;
                }
            }
            if (!hasOrderId) {
                OrderStatusBO orderStatusBO = new OrderStatusBO();
                orderStatusBO.setOrderId(orderId);
                orderStatusList.add(orderStatusBO);
            }
        }
        return orderStatusList;
    }

    @Override
    public OrderAmountVO getOrdersActualAmount(List<Long> orderIds) {
        return orderMapper.getOrdersActualAmount(orderIds);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateByToPaySuccess(List<Long> orderIds) {
        orderMapper.updateByToPaySuccess(orderIds);
        orderIds.forEach(id -> consumerMessages.order(id,"PAID"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void completeZeroAmountOrders(List<Long> orderIds) {
        if (CollectionUtil.isEmpty(orderIds) || orderMapper.completeZeroAmountOrders(orderIds) != orderIds.size()) {
            throw new com.mall4j.cloud.order.service.checkout.CheckoutException(
                    "ORDER_STATE_CONFLICT", "零元子订单金额或支付状态已变化，提交已回滚");
        }
        orderIds.forEach(id -> consumerMessages.order(id,"PAID"));
    }

    @Override
    public List<OrderSimpleAmountInfoBO> getOrdersSimpleAmountInfo(List<Long> orderIds) {
        return orderMapper.getOrdersSimpleAmountInfo(orderIds);
    }

    /**
     * 取消订单和mq日志要同时落地，所以用分布式事务
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    @io.seata.spring.annotation.GlobalTransactional(name="cancel-orders-with-activity",rollbackFor=Exception.class)
    public void cancelOrderAndGetCancelOrderIds(List<Long> orderIds) {
        List<OrderStatusBO> ordersStatus = orderMapper.getOrdersStatus(orderIds);
        List<Long> cancelOrderIds = new ArrayList<>();
        for (OrderStatusBO orderStatusBO : ordersStatus) {
            if (orderStatusBO.getStatus() == null || !Objects.equals(orderStatusBO.getStatus(), OrderStatus.CLOSE.value()))  {
                cancelOrderIds.add(orderStatusBO.getOrderId());
            }
        }
        if (CollectionUtil.isEmpty(cancelOrderIds)) {
            return;
        }
        int cancelledCount = orderMapper.cancelOrders(cancelOrderIds);
        if (cancelledCount == 0) {
            return;
        }
        // 解锁库存状态
        commercialSettlement.releaseClosed(cancelOrderIds);
        cancelOrderIds.forEach(id -> consumerMessages.order(id,"CANCELLED"));
        notifyStockReleaseAfterCommit(cancelOrderIds);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @io.seata.spring.annotation.GlobalTransactional(name="cancel-order-with-activity",rollbackFor=Exception.class)
    public void cancelOrderAtVersion(Long orderId, Long userId, Long version) {
        int changed = orderMapper.cancelOrderAtVersion(orderId, userId, version);
        if (changed != 1) throw new com.mall4j.cloud.order.service.checkout.CheckoutException(
                "VERSION_CONFLICT", "订单状态或版本已变化，请刷新后重试");
        commercialSettlement.releaseClosed(List.of(orderId));
        consumerMessages.order(orderId,"CANCELLED");
        notifyStockReleaseAfterCommit(List.of(orderId));
    }

    @Override
    public void notifyStockReleaseAfterCommit(List<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) return;
        List<Long> committedIds = List.copyOf(orderIds);
        if (RootContext.getXID() != null) {
            // A local AT branch commit is still reversible. Publish only after the
            // coordinating global transaction is committed, never on rollback/UNKNOWN.
            TransactionHookManager.registerHook(new TransactionHookAdapter() {
                @Override public void afterCommit() { publishCommittedStockRelease(committedIds); }
            });
        } else if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { publishCommittedStockRelease(committedIds); }
            });
        } else {
            publishCommittedStockRelease(committedIds);
        }
    }

    private void publishCommittedStockRelease(List<Long> orderIds) {
        try {
            var result = stockMqTemplate.syncSend(RocketMqConstant.STOCK_UNLOCK_TOPIC, new GenericMessage<>(orderIds));
            if (result == null || !Objects.equals(result.getSendStatus(), SendStatus.SEND_OK)) {
                log.warn("Committed cancellation stock notification not acknowledged; count={}, status={}; delayed reservation verification remains active",
                        orderIds.size(), result == null ? "NO_RESULT" : result.getSendStatus());
            }
        } catch (Exception failure) {
            // The cancellation is already committed. A notification failure cannot
            // truthfully turn it into a failed/rolled-back API result. The previously
            // scheduled reservation-verification message is the recovery fallback.
            log.warn("Committed cancellation stock notification failed; count={}, failureType={}; delayed reservation verification remains active",
                    orderIds.size(), failure.getClass().getSimpleName());
        }
    }

    @Override
    public Order getOrderByOrderIdAndUserId(Long orderId, Long userId) {
        Order order = orderMapper.getOrderByOrderIdAndUserId(orderId, userId);
        if (order == null) {
            // 订单不存在
            throw new Mall4cloudException(ResponseEnum.ORDER_NOT_EXIST);
        }
        return order;
    }

    @Override
    public OrderVO getOrderByOrderId(Long orderId) {
        Order order = orderMapper.getOrderByOrderIdAndShopId(orderId, AuthUserContext.get().getTenantId());
        if (order == null) {
            // 订单不存在
            throw new Mall4cloudException(ResponseEnum.ORDER_NOT_EXIST);
        }
        return BeanUtil.map(order, OrderVO.class);
    }

    /**
     * 确认收货订单
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int receiptOrder(Long orderId, Long userId, Long version) {
        int changed=orderMapper.receiptOrder(orderId, userId, version);
        if(changed==1) consumerMessages.order(orderId,"RECEIVED");
        return changed;
    }

    @Override
    public OrderItemReviewQualificationBO getReviewQualification(Long orderItemId, Long userId) {
        return orderMapper.getReviewQualification(orderItemId, userId);
    }


    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteOrder(Long orderId, Long userId, Long version) {
        if (version != null && (version < 1 || version > Integer.MAX_VALUE)) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "version", "版本必须是有效的正整数");
        }
        // Establish ownership before touching the guard used by aftersale and shipment writes.
        getOrderByOrderIdAndUserId(orderId, userId);
        aftersaleMapper.insertFulfillmentGuard(orderId);
        if (!orderId.equals(aftersaleMapper.lockFulfillmentGuard(orderId))) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        Order order = orderMapper.lockOwnedOrderRecord(orderId, userId);
        if (order == null) throw ApiV1Exception.rejected("NOT_FOUND");
        if (!Objects.equals(order.getStatus(), OrderStatus.SUCCESS.value())
                && !Objects.equals(order.getStatus(), OrderStatus.CLOSE.value())) {
            throw new Mall4cloudException(ResponseEnum.ORDER_NOT_FINISH_OR_CLOSE);
        }
        if (Integer.valueOf(2).equals(order.getDeleteStatus())) return;
        if (version != null && !version.equals(order.getVersion())) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
        if (aftersaleMapper.hasBlockingAftersale(orderId)) {
            throw ApiV1Exception.fieldError("ORDER_STATE_CONFLICT", "orderId", "请在售后处理结束后删除订单记录");
        }
        if (orderMapper.deleteOrder(orderId, userId) != 1) {
            throw ApiV1Exception.rejected("VERSION_CONFLICT");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    @GlobalTransactional(rollbackFor = Exception.class)
    public void delivery(DeliveryOrderDTO deliveryOrderParam) {
        //修改为发货状态
        Date date = new Date();
        Order order = new Order();
        order.setOrderId(deliveryOrderParam.getOrderId());
        order.setStatus(OrderStatus.CONSIGNMENT.value());
        order.setUpdateTime(date);
        order.setDeliveryTime(date);
        //无需物流
        order.setDeliveryType(DeliveryType.NOT_DELIVERY.value());
        orderMapper.update(order);

    }

    @Override
    public SubmitOrderPayAmountInfoBO getSubmitOrderPayAmountInfo(long[] orderIdList) {
        return orderMapper.getSubmitOrderPayAmountInfo(orderIdList);
    }

    @Override
    public EsOrderBO getEsOrder(Long orderId) {
        return orderMapper.getEsOrder(orderId);
    }


    public List<Order> saveOrder(Long userId, ShopCartOrderMergerVO mergerOrder) {
        return saveOrder(userId, mergerOrder, CartCleanupPolicy.DELETE_PURCHASED_ITEMS);
    }

    public List<Order> saveOrder(Long userId, ShopCartOrderMergerVO mergerOrder, CartCleanupPolicy cartCleanupPolicy) {
        OrderAddr orderAddr = BeanUtil.map(mergerOrder.getUserAddr(), OrderAddr.class);
        // 地址信息
        if (Objects.isNull(orderAddr)) {
            // 请填写收货地址
            throw new Mall4cloudException("请填写收货地址");
        }
        // UserAddrVO intentionally omits its owner across the public contract.
        // The trusted checkout principal owns the newly frozen address.
        orderAddr.setOrderAddrId(null);
        orderAddr.setUserId(userId);
        // 保存收货地址
        orderAddrService.save(orderAddr);
        // 订单商品参数
        List<ShopCartOrderVO> shopCartOrders = mergerOrder.getShopCartOrders();
        List<Order> orders = new ArrayList<>();
        List<OrderItem> orderItems = new ArrayList<>();
        List<Long> shopCartItemIds = new ArrayList<>();
        if(CollectionUtil.isNotEmpty(shopCartOrders)) {
            // 每个店铺生成一个订单
            for (ShopCartOrderVO shopCartOrderDto : shopCartOrders) {
                Order order = getOrder(userId, mergerOrder.getDvyType(), shopCartOrderDto);
                List<OrderItem> shopOrderItems = new ArrayList<>();
                for (ShopCartItemVO shopCartItemVO : shopCartOrderDto.getShopCartItemVO()) {
                    OrderItem orderItem = getOrderItem(order, shopCartItemVO);
                    shopOrderItems.add(orderItem);
                    orderItems.add(orderItem);
                    if (shopCartItemVO.getCartItemId() != null) shopCartItemIds.add(shopCartItemVO.getCartItemId());
                }
                order.setOrderItems(shopOrderItems);
                order.setOrderAddrId(orderAddr.getOrderAddrId());
                orders.add(order);
            }
        }
        orderMapper.saveBatch(orders);
        orderItemService.saveBatch(orderItems);
        if (cartCleanupPolicy == CartCleanupPolicy.DELETE_PURCHASED_ITEMS && !shopCartItemIds.isEmpty()) {
            // Delete only the cart rows that backed this transaction's selected order lines.
            // A Feign call can return HTTP 200 with a rejected business result.
            // Propagate it to the enclosing transaction instead of confirming a partial checkout.
            var cleanup = shopCartFeignClient.deleteItem(shopCartItemIds);
            if (cleanup == null || !cleanup.isSuccess()) {
                throw com.mall4j.cloud.common.exception.ApiV1Exception.fieldError(
                        "SERVICE_UNAVAILABLE", "cart", "购物车清理结果未确认，请先查询原提交结果");
            }
        }
        return orders;
    }

    private OrderItem getOrderItem(Order order, ShopCartItemVO shopCartItem) {
        OrderItem orderItem = new OrderItem();
        orderItem.setOrderId(order.getOrderId());
        orderItem.setShopId(shopCartItem.getShopId());
        orderItem.setSkuId(shopCartItem.getSkuId());
        orderItem.setSpuId(shopCartItem.getSpuId());
        orderItem.setSkuName(shopCartItem.getSkuName());
        orderItem.setCount(shopCartItem.getCount());
        orderItem.setSpuName(shopCartItem.getSpuName());
        orderItem.setPic(shopCartItem.getImgUrl());
        orderItem.setPrice(shopCartItem.getSkuPriceFee());
        orderItem.setUserId(order.getUserId());
        orderItem.setSpuTotalAmount(shopCartItem.getTotalAmount());
        orderItem.setShopCartTime(shopCartItem.getCreateTime());
        // 订单项支付金额
        orderItem.setSpuTotalAmount(shopCartItem.getTotalAmount());
        return orderItem;
    }

    private Order getOrder(Long userId, Integer dvyType, ShopCartOrderVO shopCartOrderDto) {
        ServerResponseEntity<Long> segmentIdResponse = segmentFeignClient.getSegmentId(Order.DISTRIBUTED_ID_KEY);
        if (!segmentIdResponse.isSuccess()) {
            throw new Mall4cloudException("获取订单id失败");
        }
        // 订单信息
        Order order = new Order();
        order.setOrderId(segmentIdResponse.getData());
        order.setShopId(shopCartOrderDto.getShopId());
        order.setShopName(shopCartOrderDto.getShopName());

        // 用户id
        order.setUserId(userId);
        // 商品总额
        order.setTotal(shopCartOrderDto.getTotal());
        order.setStatus(OrderStatus.UNPAY.value());
        order.setIsPayed(0);
        order.setDeleteStatus(0);
        order.setAllCount(shopCartOrderDto.getTotalCount());
        // Checkout selects EXPRESS on the server; legacy no-logistics callers retain type 3.
        DeliveryType delivery = dvyType == null ? DeliveryType.NOT_DELIVERY : DeliveryType.instance(dvyType);
        if (delivery == null) throw com.mall4j.cloud.common.exception.ApiV1Exception.fieldError("VALIDATION_FAILED", "deliveryType", "不支持此配送类型");
        order.setDeliveryType(delivery.value());
        return order;
    }

    @Override
    public Order getOrderAndOrderItemData(Long orderId, Long shopId) {
        return orderMapper.getOrderAndOrderItemData(orderId, shopId);
    }

    @Override
    public OrderCountVO countNumberOfStatus(Long userId) {
        return orderMapper.countNumberOfStatus(userId);
    }
}
