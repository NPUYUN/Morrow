package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.api.product.feign.ProductFeignClient;
import com.mall4j.cloud.api.product.feign.ShopCartFeignClient;
import com.mall4j.cloud.api.product.manager.ShopCartAdapter;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.order.vo.ShopCartVO;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutPricingServiceTest {
    @Mock private ShopCartAdapter shopCartAdapter;
    @Mock private ShopCartFeignClient shopCartFeignClient;
    @Mock private ProductFeignClient productFeignClient;
    @Mock private UserAddrFeignClient userAddrFeignClient;
    @InjectMocks private CheckoutPricingService service;

    @BeforeEach
    void setAddress() {
        lenient().when(userAddrFeignClient.getUserAddrByAddrId(9L))
                .thenReturn(ServerResponseEntity.success(new UserAddrVO()));
    }

    @Test
    void pricesSelectedItemsAcrossTwoShopsAsIntegerFen() {
        ShopCartItemVO one = cartItem(11L, 101L, 1001L, 1L, 2);
        ShopCartItemVO two = cartItem(12L, 202L, 2002L, 2L, 3);
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L, List.of(11L, 12L)))
                .thenReturn(ServerResponseEntity.success(List.of(one, two)));
        when(productFeignClient.getAvailability(101L, 1001L, 2))
                .thenReturn(ServerResponseEntity.success(product(1L, 125L, 8, true)));
        when(productFeignClient.getAvailability(202L, 2002L, 3))
                .thenReturn(ServerResponseEntity.success(product(2L, 100L, 8, true)));
        when(shopCartAdapter.conversionShopCart(anyList())).thenReturn(List.of(shop(1L, "Shop A", 250L, one), shop(2L, "Shop B", 300L, two)));

        CheckoutQuoteRequest request = request(List.of("11", "12"));
        CheckoutPricingResult result = service.price(77L, request, "quote", "token");

        assertEquals(550L, result.snapshot().payableFee());
        assertEquals(2, result.snapshot().shops().size());
        assertEquals(List.of(250L, 300L), result.snapshot().shops().stream().map(CheckoutQuoteSnapshot.Shop::payableFee).toList());
        assertEquals(List.of(11L, 12L), result.merger().getShopCartOrders().stream()
                .flatMap(order -> order.getShopCartItemVO().stream()).map(ShopCartItemVO::getCartItemId).sorted().toList());
        assertEquals(550L, result.merger().getTotal());
    }

    @Test
    void reportsInsufficientAvailableStockWithRequoteDetails() {
        ShopCartItemVO item = cartItem(11L, 101L, 1001L, 1L, 4);
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L, List.of(11L)))
                .thenReturn(ServerResponseEntity.success(List.of(item)));
        ProductAvailabilityVO product = product(1L, 125L, 3, false);
        product.setOutOfStock(true);
        when(productFeignClient.getAvailability(101L, 1001L, 4)).thenReturn(ServerResponseEntity.success(product));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.price(77L, request(List.of("11")), "quote", "token"));

        assertEquals("OUT_OF_STOCK", error.getReason());
        assertEquals(4, error.getData().requestedCount());
        assertEquals(3, error.getData().availableStock());
        assertEquals("1001", error.getData().skuId());
        verify(shopCartAdapter, never()).conversionShopCart(anyList());
    }

    @Test
    void rejectsAClosedShopEvenWhenTheSkuHasStock() {
        ShopCartItemVO item = cartItem(11L, 101L, 1001L, 1L, 2);
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L, List.of(11L)))
                .thenReturn(ServerResponseEntity.success(List.of(item)));
        ProductAvailabilityVO product = product(1L, 125L, 8, false);
        product.setUnavailableReason("店铺已停业，暂不可购买");
        when(productFeignClient.getAvailability(101L, 1001L, 2)).thenReturn(ServerResponseEntity.success(product));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.price(77L, request(List.of("11")), "quote", "token"));

        assertEquals("PRODUCT_UNAVAILABLE", error.getReason());
        assertEquals("店铺已停业，暂不可购买", error.getMessage());
        verify(shopCartAdapter, never()).conversionShopCart(anyList());
    }

    @Test
    void rejectsDuplicateCartIdsInsteadOfSilentlyChangingTheQuote() {
        CheckoutException error = assertThrows(CheckoutException.class,
                () -> CheckoutPricingService.parseCartIds(List.of("11", "11")));
        assertEquals("CART_ITEM_INVALID", error.getReason());
    }

    private CheckoutQuoteRequest request(List<String> cartIds) {
        CheckoutQuoteRequest request = new CheckoutQuoteRequest();
        request.setAddressId("9");
        request.setCartItemIds(cartIds);
        return request;
    }

    private ShopCartItemVO cartItem(long cartId, long spuId, long skuId, long shopId, int count) {
        ShopCartItemVO item = new ShopCartItemVO();
        item.setCartItemId(cartId);
        item.setSpuId(spuId);
        item.setSkuId(skuId);
        item.setShopId(shopId);
        item.setCount(count);
        item.setIsChecked(1);
        item.setImgUrl("image");
        return item;
    }

    private ProductAvailabilityVO product(long shopId, long priceFee, int stock, boolean available) {
        ProductAvailabilityVO result = new ProductAvailabilityVO();
        result.setShopId(shopId);
        result.setSkuPriceFee(priceFee);
        result.setAvailableStock(stock);
        result.setAvailable(available);
        return result;
    }

    private ShopCartVO shop(long shopId, String name, long total, ShopCartItemVO item) {
        ShopCartVO shop = new ShopCartVO();
        shop.setShopId(shopId);
        shop.setShopName(name);
        shop.setTotal(total);
        shop.setTotalCount(item.getCount());
        shop.setshopCartItem(List.of(item));
        return shop;
    }
}
