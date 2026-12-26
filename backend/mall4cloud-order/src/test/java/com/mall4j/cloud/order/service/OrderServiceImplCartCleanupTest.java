package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.product.feign.ShopCartFeignClient;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.order.vo.ShopCartOrderMergerVO;
import com.mall4j.cloud.common.order.vo.ShopCartOrderVO;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderAddr;
import com.mall4j.cloud.order.service.impl.OrderServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceImplCartCleanupTest {
    @Mock private OrderMapper orderMapper;
    @Mock private OrderItemService orderItemService;
    @Mock private SegmentFeignClient segmentFeignClient;
    @Mock private ShopCartFeignClient shopCartFeignClient;
    @Mock private OrderAddrService orderAddrService;
    @InjectMocks private OrderServiceImpl service;

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"1,1", "3,3", ",3"})
    void persistsServerSelectedDeliveryAndKeepsLegacyNoLogistics(Integer selected,int expected) {
        setupOrderId();
        var input=merger(line(null));input.setDvyType(selected);
        var orders=service.saveOrder(7L,input,CartCleanupPolicy.NONE);
        assertEquals(expected,orders.get(0).getDeliveryType());
        verify(orderMapper).saveBatch(argThat(saved -> saved.get(0).getDeliveryType()==expected));
    }

    @Test
    void buyNowDoesNotCallCartDeleteEvenThoughOrderLineHasNoCartId() {
        setupOrderId();

        service.saveOrder(7L, merger(line(null)), CartCleanupPolicy.NONE);

        verify(orderMapper).saveBatch(anyList());
        verify(orderItemService).saveBatch(anyList());
        verifyNoInteractions(shopCartFeignClient);
    }

    @Test
    void cartSubmissionDeletesOnlyCartRowsRepresentedByPurchasedLines() {
        setupOrderId();

        when(shopCartFeignClient.deleteItem(List.of(11L, 12L))).thenReturn(ServerResponseEntity.success());
        service.saveOrder(7L, merger(line(11L), line(12L)), CartCleanupPolicy.DELETE_PURCHASED_ITEMS);

        verify(shopCartFeignClient).deleteItem(List.of(11L, 12L));
        verifyNoMoreInteractions(shopCartFeignClient);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void missingOrRejectedCartCleanupMustAbortCheckout(boolean missing) {
        setupOrderId();
        ServerResponseEntity<Void> response = missing ? null : ServerResponseEntity.showFailMsg("rejected");
        when(shopCartFeignClient.deleteItem(List.of(11L))).thenReturn(response);
        var error = assertThrows(com.mall4j.cloud.common.exception.ApiV1Exception.class,
                () -> service.saveOrder(7L, merger(line(11L)), CartCleanupPolicy.DELETE_PURCHASED_ITEMS));
        assertEquals("SERVICE_UNAVAILABLE", error.getCode());
        verify(shopCartFeignClient).deleteItem(List.of(11L));
    }

    private void setupOrderId() {
        when(segmentFeignClient.getSegmentId(Order.DISTRIBUTED_ID_KEY)).thenReturn(ServerResponseEntity.success(901L));
    }

    private ShopCartOrderMergerVO merger(ShopCartItemVO... items) {
        ShopCartOrderVO shop = new ShopCartOrderVO();
        shop.setShopId(5L);
        shop.setShopName("shop");
        shop.setTotal((long) items.length * 100);
        shop.setTotalCount(items.length);
        shop.setShopCartItemVO(List.of(items));
        ShopCartOrderMergerVO merger = new ShopCartOrderMergerVO();
        merger.setUserAddr(new UserAddrVO());
        merger.setTotal(shop.getTotal());
        merger.setTotalCount(shop.getTotalCount());
        merger.setShopCartOrders(List.of(shop));
        return merger;
    }

    private ShopCartItemVO line(Long cartId) {
        ShopCartItemVO item = new ShopCartItemVO();
        item.setCartItemId(cartId);
        item.setShopId(5L);
        item.setSpuId(101L);
        item.setSkuId(1001L);
        item.setCount(1);
        item.setSkuName("standard");
        item.setSpuName("course");
        item.setSkuPriceFee(100L);
        item.setTotalAmount(100L);
        return item;
    }
}
