package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.product.dto.shopcart.ChangeShopCartItemDTO;
import com.mall4j.cloud.product.dto.shopcart.CheckShopCartItemDTO;
import com.mall4j.cloud.product.mapper.ShopCartItemMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.model.ShopCartItem;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.service.ProductAvailabilityService;
import com.mall4j.cloud.product.service.SkuService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ShopCartServiceImplTest {

    private static final long USER_ID = 101L;
    private static final long OTHER_USER_ID = 202L;
    private static final long SPU_ID = 10L;
    private static final long OLD_SKU_ID = 20L;
    private static final long NEW_SKU_ID = 21L;
    private static final long CART_ITEM_ID = 300L;

    private ShopCartServiceImpl service;
    private ShopCartItemMapper cartMapper;
    private SkuStockMapper stockMapper;
    private ProductAvailabilityService availabilityService;
    private SkuService skuService;

    @BeforeEach
    void setUp() throws Exception {
        service = new ShopCartServiceImpl();
        cartMapper = mock(ShopCartItemMapper.class);
        stockMapper = mock(SkuStockMapper.class);
        availabilityService = mock(ProductAvailabilityService.class);
        skuService = mock(SkuService.class);
        setField(service, "shopCartItemMapper", cartMapper);
        setField(service, "skuStockMapper", stockMapper);
        setField(service, "productAvailabilityService", availabilityService);
        setField(service, "skuService", skuService);
    }

    @Test
    void rejectsAddingTwoWhenThreeAreInCartAndStockIsFour() {
        ShopCartItem line = item(CART_ITEM_ID, USER_ID, OLD_SKU_ID, 3);
        when(stockMapper.getBySkuIdForUpdate(OLD_SKU_ID)).thenReturn(stock(OLD_SKU_ID, 4));
        when(cartMapper.listByUserIdAndSkuIdForUpdate(USER_ID, OLD_SKU_ID)).thenReturn(Collections.singletonList(line));
        when(cartMapper.getByIdAndUserIdForUpdate(CART_ITEM_ID, USER_ID)).thenReturn(line);
        when(availabilityService.checkAvailability(SPU_ID, OLD_SKU_ID, 5)).thenReturn(unavailable(4, "库存不足，当前可售库存为4件"));

        ServerResponseEntity<Void> response = service.changeShopCartItem(USER_ID, change(OLD_SKU_ID, 2, CART_ITEM_ID));

        assertFalse(response.isSuccess());
        verify(cartMapper, never()).updateCountByIdAndUserId(anyLong(), anyLong(), anyInt());
        verify(cartMapper, never()).save(any());
    }

    @Test
    void rejectsDecrementToZeroAndRequiresTheDeleteOperation() {
        ShopCartItem line = item(CART_ITEM_ID, USER_ID, OLD_SKU_ID, 3);
        SkuVO sku = new SkuVO();
        sku.setSpuId(SPU_ID);
        when(stockMapper.getBySkuIdForUpdate(OLD_SKU_ID)).thenReturn(stock(OLD_SKU_ID, 4));
        when(cartMapper.listByUserIdAndSkuIdForUpdate(USER_ID, OLD_SKU_ID)).thenReturn(Collections.singletonList(line));
        when(cartMapper.getByIdAndUserIdForUpdate(CART_ITEM_ID, USER_ID)).thenReturn(line);
        when(skuService.getSkuBySkuId(OLD_SKU_ID)).thenReturn(sku);
        when(cartMapper.updateCountByIdAndUserId(CART_ITEM_ID, USER_ID, 2)).thenReturn(1);

        assertTrue(service.changeShopCartItem(USER_ID, change(OLD_SKU_ID, -1, CART_ITEM_ID)).isSuccess());
        verify(cartMapper).updateCountByIdAndUserId(CART_ITEM_ID, USER_ID, 2);

        ServerResponseEntity<Void> zero = service.changeShopCartItem(USER_ID,
                change(OLD_SKU_ID, -3, CART_ITEM_ID));
        assertFalse(zero.isSuccess());
        assertEquals("QUANTITY_INVALID", zero.getCode());
        verify(cartMapper, never()).deleteOneByIdAndUserId(CART_ITEM_ID, USER_ID);

        when(cartMapper.getByIdAndUserIdForUpdate(CART_ITEM_ID, USER_ID)).thenReturn(line);
        when(cartMapper.deleteShopCartItemsByShopCartItemIds(USER_ID, Collections.singletonList(CART_ITEM_ID)))
                .thenReturn(1);
        assertTrue(service.deleteShopCartItemsByShopCartItemIds(USER_ID,
                Collections.singletonList(CART_ITEM_ID)).isSuccess());
        verify(cartMapper).deleteShopCartItemsByShopCartItemIds(USER_ID, Collections.singletonList(CART_ITEM_ID));
    }

    @Test
    void rejectsCartItemFromAnotherAccount() {
        when(stockMapper.getBySkuIdForUpdate(OLD_SKU_ID)).thenReturn(stock(OLD_SKU_ID, 4));
        when(cartMapper.listByUserIdAndSkuIdForUpdate(USER_ID, OLD_SKU_ID)).thenReturn(Collections.emptyList());
        when(cartMapper.getByIdAndUserIdForUpdate(CART_ITEM_ID, USER_ID)).thenReturn(null);

        ServerResponseEntity<Void> response = service.changeShopCartItem(USER_ID, change(OLD_SKU_ID, -1, CART_ITEM_ID));

        assertFalse(response.isSuccess());
        verify(cartMapper, never()).deleteOneByIdAndUserId(CART_ITEM_ID, USER_ID);
        verify(cartMapper, never()).updateCountByIdAndUserId(anyLong(), anyLong(), anyInt());
        verify(cartMapper, never()).getByIdAndUserIdForUpdate(CART_ITEM_ID, OTHER_USER_ID);
    }

    @Test
    void rejectsDecrementWhenSkuWasRemovedInsteadOfMutatingAnUnresolvableLine() {
        ShopCartItem line = item(CART_ITEM_ID, USER_ID, OLD_SKU_ID, 3);
        when(stockMapper.getBySkuIdForUpdate(OLD_SKU_ID)).thenReturn(stock(OLD_SKU_ID, 4));
        when(cartMapper.listByUserIdAndSkuIdForUpdate(USER_ID, OLD_SKU_ID)).thenReturn(Collections.singletonList(line));
        when(cartMapper.getByIdAndUserIdForUpdate(CART_ITEM_ID, USER_ID)).thenReturn(line);
        when(skuService.getSkuBySkuId(OLD_SKU_ID)).thenReturn(null);

        ServerResponseEntity<Void> response = service.changeShopCartItem(USER_ID,
                change(OLD_SKU_ID, -1, CART_ITEM_ID));

        assertFalse(response.isSuccess());
        assertEquals("NOT_FOUND", response.getCode());
        verify(cartMapper, never()).updateCountByIdAndUserId(anyLong(), anyLong(), anyInt());
    }

    @Test
    void keepsOldUniAppSkuSwitchAndMovesTheExistingQuantity() {
        ShopCartItem source = item(CART_ITEM_ID, USER_ID, OLD_SKU_ID, 3);
        when(stockMapper.getBySkuIdForUpdate(anyLong())).thenReturn(stock(OLD_SKU_ID, 10));
        when(cartMapper.getByIdAndUserIdForUpdate(CART_ITEM_ID, USER_ID)).thenReturn(source);
        when(cartMapper.listByUserIdAndSkuIdForUpdate(USER_ID, NEW_SKU_ID)).thenReturn(Collections.emptyList());
        ProductAvailabilityVO available = new ProductAvailabilityVO();
        available.setAvailable(true);
        available.setShopId(7L);
        available.setSkuPriceFee(1250L);
        when(availabilityService.checkAvailability(SPU_ID, NEW_SKU_ID, 3)).thenReturn(available);
        when(cartMapper.updateSkuAndCountByIdAndUserId(CART_ITEM_ID, USER_ID, SPU_ID, 7L,
                OLD_SKU_ID, NEW_SKU_ID, 3, 1250L)).thenReturn(1);

        ChangeShopCartItemDTO request = change(NEW_SKU_ID, 3, CART_ITEM_ID);
        request.setOldSkuId(OLD_SKU_ID);
        assertTrue(service.changeShopCartItem(USER_ID, request).isSuccess());

        verify(cartMapper).updateSkuAndCountByIdAndUserId(CART_ITEM_ID, USER_ID, SPU_ID, 7L,
                OLD_SKU_ID, NEW_SKU_ID, 3, 1250L);
        verify(stockMapper).getBySkuIdForUpdate(OLD_SKU_ID);
        verify(stockMapper).getBySkuIdForUpdate(NEW_SKU_ID);
    }

    @Test
    void refusesToReadCartIdsThatAreNotOwnedByTheRequestedAccount() {
        when(cartMapper.getShopCartItemsByIds(USER_ID, Collections.singletonList(CART_ITEM_ID)))
                .thenReturn(Collections.emptyList());

        org.junit.jupiter.api.Assertions.assertThrows(Mall4cloudException.class,
                () -> service.getShopCartItemsByUserIdAndIds(USER_ID, Collections.singletonList(CART_ITEM_ID)));

        verify(cartMapper).getShopCartItemsByIds(USER_ID, Collections.singletonList(CART_ITEM_ID));
    }

    @Test
    void rejectsDeletingAnyCartItemThatBelongsToAnotherAccount() {
        when(cartMapper.getByIdAndUserIdForUpdate(CART_ITEM_ID, USER_ID)).thenReturn(null);

        ServerResponseEntity<Void> response = service.deleteShopCartItemsByShopCartItemIds(
                USER_ID, Collections.singletonList(CART_ITEM_ID));

        assertFalse(response.isSuccess());
        verify(cartMapper, never()).deleteShopCartItemsByShopCartItemIds(anyLong(), anyList());
    }

    @Test
    void rejectsCheckingAnyCartItemThatBelongsToAnotherAccount() {
        CheckShopCartItemDTO check = new CheckShopCartItemDTO();
        check.setShopCartItemId(CART_ITEM_ID);
        check.setIsChecked(1);
        when(cartMapper.getByIdAndUserIdForUpdate(CART_ITEM_ID, USER_ID)).thenReturn(null);

        ServerResponseEntity<Void> response = service.checkShopCartItems(USER_ID, Collections.singletonList(check));

        assertFalse(response.isSuccess());
        verify(cartMapper, never()).checkShopCartItems(anyLong(), anyList());
    }

    private static ChangeShopCartItemDTO change(long skuId, int count, Long cartItemId) {
        ChangeShopCartItemDTO request = new ChangeShopCartItemDTO();
        request.setSpuId(SPU_ID);
        request.setSkuId(skuId);
        request.setCount(count);
        request.setShopCartItemId(cartItemId);
        return request;
    }

    private static ShopCartItem item(long cartId, long userId, long skuId, int count) {
        ShopCartItem item = new ShopCartItem();
        item.setCartItemId(cartId);
        item.setUserId(userId);
        item.setSpuId(SPU_ID);
        item.setSkuId(skuId);
        item.setCount(count);
        item.setIsChecked(1);
        return item;
    }

    private static SkuStock stock(long skuId, int count) {
        SkuStock stock = new SkuStock();
        stock.setSkuId(skuId);
        stock.setStock(count);
        return stock;
    }

    private static ProductAvailabilityVO unavailable(int stock, String reason) {
        ProductAvailabilityVO availability = new ProductAvailabilityVO();
        availability.setAvailable(false);
        availability.setAvailableStock(stock);
        availability.setUnavailableReason(reason);
        return availability;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
