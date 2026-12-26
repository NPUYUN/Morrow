package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.product.dto.SkuStockLockDTO;
import com.mall4j.cloud.api.product.feign.ShopCartFeignClient;
import com.mall4j.cloud.api.product.feign.SkuStockLockFeignClient;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.order.vo.ShopCartOrderMergerVO;
import com.mall4j.cloud.common.order.vo.ShopCartOrderVO;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.rocketmq.config.RocketMqConstant;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.service.impl.OrderServiceImpl;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.support.GenericMessage;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceImplStockReservationTest {
    @Mock private OrderMapper orderMapper;
    @Mock private OrderItemService orderItemService;
    @Mock private OrderAddrService orderAddrService;
    @Mock private SegmentFeignClient segmentFeignClient;
    @Mock private SkuStockLockFeignClient skuStockLockFeignClient;
    @Mock private ShopCartFeignClient shopCartFeignClient;
    @Mock private RocketMQTemplate stockMqTemplate;
    @Mock private RocketMQTemplate orderCancelTemplate;
    @InjectMocks private OrderServiceImpl service;
    @Captor private ArgumentCaptor<List<SkuStockLockDTO>> reservations;
    @Captor private ArgumentCaptor<List<Order>> orders;

    @Test
    void multiShopSubmitReservesEachSkuOnlyForItsOwningChildOrder() {
        when(segmentFeignClient.getSegmentId(Order.DISTRIBUTED_ID_KEY))
                .thenReturn(ServerResponseEntity.success(101L), ServerResponseEntity.success(202L));
        when(shopCartFeignClient.deleteItem(List.of(1001L, 2002L))).thenReturn(ServerResponseEntity.success());
        when(skuStockLockFeignClient.lock(anyList())).thenReturn(ServerResponseEntity.success());
        SendResult sent = new SendResult();
        sent.setSendStatus(SendStatus.SEND_OK);
        when(orderCancelTemplate.syncSend(eq(RocketMqConstant.ORDER_CANCEL_TOPIC), any(GenericMessage.class),
                eq(RocketMqConstant.TIMEOUT), eq(RocketMqConstant.CANCEL_ORDER_DELAY_LEVEL))).thenReturn(sent);
        ShopCartOrderMergerVO merger = new ShopCartOrderMergerVO();
        merger.setUserAddr(new UserAddrVO());
        merger.setDvyType(3);
        merger.setShopCartOrders(List.of(shop(1L, 11L, 1001L), shop(2L, 22L, 2002L)));

        assertEquals(List.of(101L, 202L), service.submit(7L, merger));

        verify(skuStockLockFeignClient).lock(reservations.capture());
        assertEquals(2, reservations.getValue().size());
        assertEquals(List.of(101L, 202L), reservations.getValue().stream().map(SkuStockLockDTO::getOrderId).toList());
        assertEquals(List.of(1001L, 2002L), reservations.getValue().stream().map(SkuStockLockDTO::getSkuId).toList());
        assertEquals(List.of(1, 1), reservations.getValue().stream().map(SkuStockLockDTO::getCount).toList());
        verify(orderMapper).saveBatch(orders.capture());
        assertEquals(List.of(1, 1), orders.getValue().stream().map(order -> order.getOrderItems().size()).toList());
    }

    @Test
    void aChangedChildPreventsTheFreeOrderBatchFromCompleting() {
        when(orderMapper.completeZeroAmountOrders(List.of(101L, 202L))).thenReturn(1);

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.completeZeroAmountOrders(List.of(101L, 202L)));

        assertEquals("ORDER_STATE_CONFLICT", error.getReason());
    }

    private ShopCartOrderVO shop(Long shopId, Long spuId, Long skuId) {
        ShopCartItemVO item = new ShopCartItemVO();
        item.setCartItemId(skuId);
        item.setShopId(shopId);
        item.setSpuId(spuId);
        item.setSkuId(skuId);
        item.setCount(1);
        item.setSkuPriceFee(100L);
        item.setTotalAmount(100L);
        ShopCartOrderVO shop = new ShopCartOrderVO();
        shop.setShopId(shopId);
        shop.setShopName("Shop " + shopId);
        shop.setTotal(100L);
        shop.setTotalCount(1);
        shop.setShopCartItemVO(List.of(item));
        return shop;
    }
}
