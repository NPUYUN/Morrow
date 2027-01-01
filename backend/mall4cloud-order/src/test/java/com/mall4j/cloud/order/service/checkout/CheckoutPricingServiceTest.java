package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.api.product.feign.ProductFeignClient;
import com.mall4j.cloud.api.product.feign.SkuFeignClient;
import com.mall4j.cloud.api.product.feign.ShopCartFeignClient;
import com.mall4j.cloud.api.product.manager.ShopCartAdapter;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.api.product.bo.EsProductBO;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponQuoteRequest;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.common.order.vo.ShopCartItemVO;
import com.mall4j.cloud.common.order.vo.ShopCartVO;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.BuyNowQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutPricingServiceTest {
    @Mock private ShopCartAdapter shopCartAdapter;
    @Mock private ShopCartFeignClient shopCartFeignClient;
    @Mock private ProductFeignClient productFeignClient;
    @Mock private SkuFeignClient skuFeignClient;
    @Mock private UserAddrFeignClient userAddrFeignClient;
    @Mock private PointsFeignClient pointsFeignClient;
    @Mock private CouponFeignClient couponFeignClient;
    @Mock private com.mall4j.cloud.api.product.feign.CommercialPricingFeignClient commercialPrices;
    @Mock private FreightPricingService freightPricing;
    private final java.util.List<ProductAvailabilityVO> productFacts = new java.util.ArrayList<>();
    private final java.util.Map<Long,Long> skuShops = new java.util.HashMap<>();
    @InjectMocks private CheckoutPricingService service;

    @BeforeEach
    void setAddress() {
        // Exercise the experimental calculation separately from its default-off release boundary.
        org.springframework.test.util.ReflectionTestUtils.setField(service, "marketingTransactionsEnabled", true);
        UserAddrVO address = new UserAddrVO(); address.setProvinceId(61L);
        lenient().when(userAddrFeignClient.getUserAddrByAddrId(9L))
                .thenReturn(ServerResponseEntity.success(address));
        // Both authoritative services confirm the unchanged base price and explicit free freight.
        lenient().when(commercialPrices.price(any())).thenAnswer(invocation -> {
            var request = (com.mall4j.cloud.api.product.dto.CommercialPriceRequest)invocation.getArgument(0);
            var fact = productFacts.stream().filter(value -> request.skuId().equals(value.getSkuId())
                    || value.getShopId().equals(skuShops.get(request.skuId())))
                    .findFirst().orElseThrow(() -> new AssertionError("Missing commercial-price fixture for SKU " + request.skuId()));
            return ServerResponseEntity.success(new com.mall4j.cloud.api.product.vo.CommercialPrice(
                    request.skuId().toString(), fact.getShopId().toString(), fact.getSkuPriceFee(), null,
                    null, null, null, null, null, fact.getSkuPriceFee(), "BASE"));
        });
        lenient().when(freightPricing.require(anyLong(), eq(61L), anyLong(), any())).thenAnswer(invocation ->
                new FreightPricingService.Result("AVAILABLE", 0L, null, invocation.getArgument(2), null, 1, "61"));
        lenient().when(pointsFeignClient.preview(any())).thenReturn(ServerResponseEntity.success(
                Map.of("pointsFee",0L,"availablePoints",0L)));
        lenient().when(couponFeignClient.preview(any())).thenReturn(ServerResponseEntity.success(emptyCouponQuote()));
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
        assertEquals(1, result.merger().getDvyType());
    }

    @Test
    void maxSizeMultiShopQuoteKeepsSnapshotLinesMappedWithoutDroppingAuthoritativeReads() {
        List<String> cartIds = new java.util.ArrayList<>();
        List<ShopCartItemVO> cartItems = new java.util.ArrayList<>();
        Map<Long, List<ShopCartItemVO>> itemsByShop = new java.util.LinkedHashMap<>();
        Map<Long, Long> shopByCartItem = new java.util.HashMap<>();
        for (int i = 0; i < 100; i++) {
            long cartId = 10_000L + i;
            long skuId = 20_000L + i;
            long shopId = 1L + i % 20;
            ShopCartItemVO item = cartItem(cartId, 30_000L + i, skuId, shopId, 1);
            cartIds.add(Long.toString(cartId));
            cartItems.add(item);
            itemsByShop.computeIfAbsent(shopId, ignored -> new java.util.ArrayList<>()).add(item);
            shopByCartItem.put(cartId, shopId);
        }
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L,
                cartIds.stream().map(Long::parseLong).toList()))
                .thenReturn(ServerResponseEntity.success(cartItems));
        when(productFeignClient.getAvailability(anyLong(), anyLong(), anyInt())).thenAnswer(invocation -> {
            long skuId = invocation.getArgument(1);
            return ServerResponseEntity.success(product(skuShops.get(skuId), 100L, 100, true));
        });
        List<ShopCartVO> groupedShops = new java.util.ArrayList<>();
        // Deliberately return shops in a different order from the request. Snapshot ownership
        // must follow the trusted shop id, not list position.
        for (long shopId = 20; shopId >= 1; shopId--) {
            List<ShopCartItemVO> lines = itemsByShop.get(shopId);
            ShopCartVO shop = new ShopCartVO();
            shop.setShopId(shopId);
            shop.setShopName("Shop " + shopId);
            shop.setTotal(lines.size() * 100L);
            shop.setTotalCount(lines.size());
            shop.setshopCartItem(lines);
            groupedShops.add(shop);
        }
        when(shopCartAdapter.conversionShopCart(anyList())).thenReturn(groupedShops);

        CheckoutPricingResult result = service.price(77L, request(cartIds), "quote", "token");

        assertEquals(10_000L, result.snapshot().payableFee());
        assertEquals(100, result.snapshot().shops().stream().mapToInt(shop -> shop.items().size()).sum());
        assertEquals(20, result.snapshot().shops().size());
        for (CheckoutQuoteSnapshot.Shop shop : result.snapshot().shops()) {
            assertEquals(5, shop.items().size());
            for (CheckoutQuoteSnapshot.Item item : shop.items()) {
                assertEquals(shop.shopId(), Long.toString(shopByCartItem.get(Long.parseLong(item.cartItemId()))));
                assertEquals(100L, item.itemTotalFee());
            }
        }
        // Each selected line still receives its own quantity-sensitive stock and commercial
        // price recheck; this optimization only removes repeated in-memory association scans.
        verify(productFeignClient, times(100)).getAvailability(anyLong(), anyLong(), anyInt());
        verify(commercialPrices, times(100)).price(any());
    }

    @Test
    void disabledMarketingRejectsPointsBeforeReadingOrReservingAnything() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "marketingTransactionsEnabled", false);
        CheckoutQuoteRequest request = request(List.of("11"));
        request.setPoints(1L);

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.price(77L, request, "quote", "token"));

        assertEquals("POINTS_INSUFFICIENT", error.getReason());
        verifyNoInteractions(pointsFeignClient, couponFeignClient, productFeignClient, shopCartFeignClient);
    }

    @Test
    void disabledMarketingRejectsBuyNowCouponsBeforeAnyServiceCall() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "marketingTransactionsEnabled", false);
        BuyNowQuoteRequest request = buyNowRequest("1001", 1L);
        request.setPlatformCouponId("22");

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.priceBuyNow(77L, request, "quote", "token"));

        assertEquals("COUPON_UNAVAILABLE", error.getReason());
        verifyNoInteractions(pointsFeignClient, couponFeignClient, productFeignClient, skuFeignClient, userAddrFeignClient);
    }

    @Test
    void cashCheckoutDoesNotDependOnUnfinishedMarketingServices() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "marketingTransactionsEnabled", false);
        ShopCartItemVO item = cartItem(11L, 101L, 1001L, 1L, 1);
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L, List.of(11L)))
                .thenReturn(ServerResponseEntity.success(List.of(item)));
        when(productFeignClient.getAvailability(101L, 1001L, 1))
                .thenReturn(ServerResponseEntity.success(product(1L, 125L, 5, true)));
        when(shopCartAdapter.conversionShopCart(anyList())).thenReturn(List.of(shop(1L, "Shop A", 125L, item)));

        var result = service.price(77L, request(List.of("11")), "quote", "token");

        assertEquals(125L, result.snapshot().payableFee());
        assertEquals(0L, result.snapshot().pointsFee());
        assertEquals(0L, result.snapshot().discountFee());
        verifyNoInteractions(pointsFeignClient, couponFeignClient);
    }

    @Test
    void buyNowUsesTrustedSkuAndLiveAvailabilityWithoutTouchingCart() {
        BuyNowQuoteRequest request = buyNowRequest("1001", 2L);
        SkuVO sku = sku(1001L, 101L, "规格 A");
        ProductAvailabilityVO availability = product(7L, 125L, 8, true);
        availability.setSpuId(101L);
        availability.setSkuId(1001L);
        EsProductBO detail = productDetail(101L, 7L, "课程 A", "店铺 A");
        when(skuFeignClient.getById(1001L)).thenReturn(ServerResponseEntity.success(sku));
        when(productFeignClient.getAvailability(101L, 1001L, 2)).thenReturn(ServerResponseEntity.success(availability));
        when(productFeignClient.loadEsProductBO(101L)).thenReturn(ServerResponseEntity.success(detail));

        CheckoutPricingResult result = service.priceBuyNow(77L, request, "quote", "token");
        CheckoutPricingResult repeated = service.priceBuyNow(77L, request, "quote-2", "token-2");

        assertEquals("BUY_NOW", result.snapshot().quoteType());
        assertEquals(1, result.merger().getDvyType());
        assertTrue(result.snapshot().cartItemIds().isEmpty());
        assertNull(result.snapshot().shops().get(0).items().get(0).cartItemId());
        assertEquals("101", result.snapshot().shops().get(0).items().get(0).spuId());
        assertEquals(250L, result.snapshot().payableFee());
        assertEquals(result.snapshot().payableFee(), repeated.snapshot().payableFee());
        assertNull(result.merger().getShopCartOrders().get(0).getShopCartItemVO().get(0).getCartItemId());
        verify(skuFeignClient, times(2)).getById(1001L);
        verify(productFeignClient, times(2)).getAvailability(101L, 1001L, 2);
        verify(productFeignClient, times(2)).loadEsProductBO(101L);
        verifyNoInteractions(shopCartFeignClient, shopCartAdapter);
    }

    @Test
    void buyNowRejectsUnavailableSkuAndDoesNotCreateAQuoteInputFromCart() {
        BuyNowQuoteRequest request = buyNowRequest("1001", 3L);
        when(skuFeignClient.getById(1001L)).thenReturn(ServerResponseEntity.success(sku(1001L, 101L, "规格 A")));
        ProductAvailabilityVO availability = product(7L, 125L, 2, false);
        availability.setSpuId(101L);
        availability.setSkuId(1001L);
        availability.setOutOfStock(true);
        when(productFeignClient.getAvailability(101L, 1001L, 3)).thenReturn(ServerResponseEntity.success(availability));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.priceBuyNow(77L, request, "quote", "token"));

        assertEquals("OUT_OF_STOCK", error.getReason());
        assertEquals(2, error.getData().availableStock());
        verify(productFeignClient, never()).loadEsProductBO(anyLong());
        verifyNoInteractions(shopCartFeignClient, shopCartAdapter);
    }

    @Test
    void buyNowReturnsNotFoundForAddressOutsideTheAuthenticatedUser() {
        when(userAddrFeignClient.getUserAddrByAddrId(9L)).thenReturn(ServerResponseEntity.success(null));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.priceBuyNow(77L, buyNowRequest("1001", 1L), "quote", "token"));

        assertEquals("NOT_FOUND", error.getReason());
        verifyNoInteractions(skuFeignClient, productFeignClient, shopCartFeignClient, shopCartAdapter);
    }

    @Test
    void buyNowReturnsNotFoundForUnknownSkuBeforeProductPricing() {
        when(skuFeignClient.getById(1001L)).thenReturn(ServerResponseEntity.success(null));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.priceBuyNow(77L, buyNowRequest("1001", 1L), "quote", "token"));

        assertEquals("NOT_FOUND", error.getReason());
        verify(productFeignClient, never()).getAvailability(anyLong(), anyLong(), anyInt());
        verifyNoInteractions(shopCartFeignClient, shopCartAdapter);
    }

    @Test
    void buyNowRejectsRemarksForAnyOtherShop() {
        BuyNowQuoteRequest request = buyNowRequest("1001", 1L);
        request.setRemarksByShop(java.util.Map.of("8", "不可用于本店"));
        when(skuFeignClient.getById(1001L)).thenReturn(ServerResponseEntity.success(sku(1001L, 101L, "规格 A")));
        ProductAvailabilityVO availability = product(7L, 125L, 8, true);
        availability.setSpuId(101L);
        availability.setSkuId(1001L);
        when(productFeignClient.getAvailability(101L, 1001L, 1)).thenReturn(ServerResponseEntity.success(availability));
        when(productFeignClient.loadEsProductBO(101L)).thenReturn(ServerResponseEntity.success(productDetail(101L, 7L, "课程 A", "店铺 A")));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.priceBuyNow(77L, request, "quote", "token"));

        assertEquals("VALIDATION_FAILED", error.getReason());
        assertTrue(error.getData().details().toString().contains("remarksByShop.8"));
        verifyNoInteractions(shopCartFeignClient, shopCartAdapter);
    }

    @Test
    void buyNowRetainsPlatformAndPerShopCouponFieldsAndRejectsUnconfirmedSelection() {
        BuyNowQuoteRequest request = buyNowRequest("1001", 1L);
        request.setPlatformCouponId("22");
        request.setShopCouponIds(java.util.Map.of("7", "33"));
        when(skuFeignClient.getById(1001L)).thenReturn(ServerResponseEntity.success(sku(1001L,101L,"规格 A")));
        ProductAvailabilityVO availability=product(7L,125L,8,true);availability.setSpuId(101L);availability.setSkuId(1001L);
        when(productFeignClient.getAvailability(101L,1001L,1)).thenReturn(ServerResponseEntity.success(availability));
        when(productFeignClient.loadEsProductBO(101L)).thenReturn(ServerResponseEntity.success(productDetail(101L,7L,"课程 A","店铺 A")));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.priceBuyNow(77L, request, "quote", "token"));

        assertEquals("COUPON_UNAVAILABLE", error.getReason());
        verifyNoInteractions(shopCartFeignClient, shopCartAdapter);
        verify(couponFeignClient).preview(any(MarketingCouponQuoteRequest.class));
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

    @Test
    void oldSingleCouponIsCompatibleButUnavailableWithoutMarketing() {
        CheckoutQuoteRequest request = request(List.of("11"));
        request.setCouponId("7");
        ShopCartItemVO item=cartItem(11L,101L,1001L,1L,1);
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L,List.of(11L))).thenReturn(ServerResponseEntity.success(List.of(item)));
        when(productFeignClient.getAvailability(101L,1001L,1)).thenReturn(ServerResponseEntity.success(product(1L,125L,5,true)));
        when(shopCartAdapter.conversionShopCart(anyList())).thenReturn(List.of(shop(1L,"Shop A",125L,item)));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.price(77L, request, "quote", "token"));

        assertEquals("COUPON_UNAVAILABLE", error.getReason());
        verify(couponFeignClient).preview(any(MarketingCouponQuoteRequest.class));
    }

    @Test
    void rejectsRemovedCouponIdsFieldEvenWhenLegacySingleCouponIsPresent() {
        CheckoutQuoteRequest request = request(List.of("11"));
        request.setCouponId("1002");
        request.setCouponIds(List.of("1001"));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.price(77L, request, "quote", "token"));

        assertEquals("VALIDATION_FAILED", error.getReason());
        verifyNoInteractions(shopCartFeignClient, productFeignClient, shopCartAdapter);
    }

    @Test
    void rejectsLegacySingleCouponCombinedWithV1CouponFields() {
        CheckoutQuoteRequest request = request(List.of("11"));
        request.setCouponId("1001");
        request.setPlatformCouponId("2001");
        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.price(77L, request, "quote", "token"));
        assertEquals("VALIDATION_FAILED", error.getReason());
        verifyNoInteractions(shopCartFeignClient, productFeignClient, shopCartAdapter);
    }

    @Test
    void selectedPointsArePreviewedAndDeductedFromPostCouponGoodsOnly() {
        CheckoutQuoteRequest request = request(List.of("11"));
        request.setPoints(1L);
        ShopCartItemVO item=cartItem(11L,101L,1001L,1L,1);
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L,List.of(11L))).thenReturn(ServerResponseEntity.success(List.of(item)));
        when(productFeignClient.getAvailability(101L,1001L,1)).thenReturn(ServerResponseEntity.success(product(1L,125L,5,true)));
        when(shopCartAdapter.conversionShopCart(anyList())).thenReturn(List.of(shop(1L,"Shop A",125L,item)));
        when(pointsFeignClient.preview(any())).thenReturn(ServerResponseEntity.success(Map.of("pointsFee",1L,"availablePoints",40L)));

        CheckoutPricingResult result=service.price(77L,request,"quote","token");

        assertEquals(1L,result.snapshot().pointsFee());
        assertEquals(40L,result.snapshot().availablePoints());
        assertEquals(124L,result.snapshot().payableFee());
        assertEquals(124L,result.snapshot().shops().get(0).payableFee());
        assertEquals(124L,result.merger().getTotal());
    }

    @Test
    void pointsShortageFromUserServicePreservesBusinessRejection() {
        CheckoutQuoteRequest request = request(List.of("11"));
        request.setPoints(1L);
        ShopCartItemVO item = cartItem(11L, 101L, 1001L, 1L, 1);
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L, List.of(11L))).thenReturn(ServerResponseEntity.success(List.of(item)));
        when(productFeignClient.getAvailability(101L, 1001L, 1)).thenReturn(ServerResponseEntity.success(product(1L, 125L, 5, true)));
        when(shopCartAdapter.conversionShopCart(anyList())).thenReturn(List.of(shop(1L, "Shop A", 125L, item)));
        org.mockito.Mockito.doThrow(com.mall4j.cloud.common.exception.ApiV1Exception.rejected("POINTS_INSUFFICIENT")).when(pointsFeignClient).preview(any());

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.price(77L, request, "quote", "token"));

        assertEquals("POINTS_INSUFFICIENT", error.getReason());
    }

    @Test
    void pointsShortageFailedEnvelopeIsNotReportedAsServiceUnavailable() {
        CheckoutQuoteRequest request = request(List.of("11"));
        request.setPoints(1L);
        ShopCartItemVO item = cartItem(11L, 101L, 1001L, 1L, 1);
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L, List.of(11L))).thenReturn(ServerResponseEntity.success(List.of(item)));
        when(productFeignClient.getAvailability(101L, 1001L, 1)).thenReturn(ServerResponseEntity.success(product(1L, 125L, 5, true)));
        when(shopCartAdapter.conversionShopCart(anyList())).thenReturn(List.of(shop(1L, "Shop A", 125L, item)));
        when(pointsFeignClient.preview(any())).thenReturn(ServerResponseEntity.fail("POINTS_INSUFFICIENT", "可用积分不足"));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.price(77L, request, "quote", "token"));

        assertEquals("POINTS_INSUFFICIENT", error.getReason());
    }

    @Test
    void appliesSelectedShopCouponToQuoteAndKeepsPerLineSourceAmounts() {
        CheckoutQuoteRequest request=request(List.of("11"));
        request.setShopCouponIds(Map.of("1","33"));
        ShopCartItemVO item=cartItem(11L,101L,1001L,1L,1);
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L,List.of(11L))).thenReturn(ServerResponseEntity.success(List.of(item)));
        when(productFeignClient.getAvailability(101L,1001L,1)).thenReturn(ServerResponseEntity.success(product(1L,125L,5,true)));
        when(shopCartAdapter.conversionShopCart(anyList())).thenReturn(List.of(shop(1L,"Shop A",125L,item)));
        Map<String,Object> selected=Map.of("couponInstanceId","33","scope","SHOP","shopId","1");
        when(couponFeignClient.preview(any())).thenReturn(ServerResponseEntity.success(Map.ofEntries(
                Map.entry("discountFee",10L),Map.entry("discountByShop",Map.of("1",10L)),Map.entry("shopCouponFeeByShop",Map.of("1",10L)),
                Map.entry("platformCouponFeeByShop",Map.of("1",0L)),Map.entry("shopCouponDiscountByLine",Map.of("0",10L)),
                Map.entry("platformCouponDiscountByLine",Map.of("0",0L)),Map.entry("shopEligibleByLine",Map.of("0",125L)),
                Map.entry("platformEligibleByLine",Map.of("0",0L)),Map.entry("discountByCouponInstance",Map.of("33",10L)),
                Map.entry("selectedCoupons",List.of(selected)),Map.entry("availableCoupons",List.of(selected)))));

        CheckoutPricingResult result=service.price(77L,request,"quote","token");

        assertEquals(10L,result.snapshot().discountFee());
        assertEquals(115L,result.snapshot().payableFee());
        assertEquals(10L,result.snapshot().shops().get(0).shopCouponFee());
        assertEquals("33",result.snapshot().shops().get(0).items().get(0).shopCouponInstanceId());
        assertEquals(10L,result.snapshot().shops().get(0).items().get(0).shopCouponFee());
        assertEquals(125L,result.snapshot().shops().get(0).items().get(0).shopCouponEligibleFee());
    }

    @Test
    void crossShopCouponAndPointsAllocationFollowsSnapshotLineOrderAndRemainsConserved() {
        CheckoutQuoteRequest request = request(List.of("11", "12"));
        request.setPlatformCouponId("44");
        request.setShopCouponIds(Map.of("1", "33"));
        request.setPoints(20L);
        ShopCartItemVO shopOne = cartItem(11L, 101L, 1001L, 1L, 2);
        ShopCartItemVO shopTwo = cartItem(12L, 202L, 2002L, 2L, 3);
        when(shopCartFeignClient.getShopCartItemsByCartItemIds(77L, List.of(11L, 12L)))
                .thenReturn(ServerResponseEntity.success(List.of(shopOne, shopTwo)));
        when(productFeignClient.getAvailability(101L, 1001L, 2))
                .thenReturn(ServerResponseEntity.success(product(1L, 125L, 8, true)));
        when(productFeignClient.getAvailability(202L, 2002L, 3))
                .thenReturn(ServerResponseEntity.success(product(2L, 100L, 8, true)));
        // The adapter's shop order defines the stable line indexes returned by the coupon service.
        when(shopCartAdapter.conversionShopCart(anyList())).thenReturn(List.of(
                shop(2L, "Shop B", 300L, shopTwo), shop(1L, "Shop A", 250L, shopOne)));
        Map<String, Object> platformCoupon = Map.of("couponInstanceId", "44", "scope", "PLATFORM");
        Map<String, Object> shopCoupon = Map.of("couponInstanceId", "33", "scope", "SHOP", "shopId", "1");
        when(couponFeignClient.preview(any(MarketingCouponQuoteRequest.class))).thenReturn(ServerResponseEntity.success(Map.ofEntries(
                Map.entry("discountFee", 30L),
                Map.entry("discountByShop", Map.of("1", 10L, "2", 20L)),
                Map.entry("shopCouponFeeByShop", Map.of("1", 10L)),
                Map.entry("platformCouponFeeByShop", Map.of("2", 20L)),
                Map.entry("shopCouponDiscountByLine", Map.of("1", 10L)),
                Map.entry("platformCouponDiscountByLine", Map.of("0", 20L)),
                Map.entry("shopEligibleByLine", Map.of("1", 250L)),
                Map.entry("platformEligibleByLine", Map.of("0", 300L)),
                Map.entry("discountByCouponInstance", Map.of("33", 10L, "44", 20L)),
                Map.entry("selectedCoupons", List.of(platformCoupon, shopCoupon)),
                Map.entry("availableCoupons", List.of(platformCoupon, shopCoupon)))));
        when(pointsFeignClient.preview(any())).thenReturn(ServerResponseEntity.success(
                Map.of("pointsFee", 20L, "availablePoints", 100L)));

        CheckoutPricingResult result = service.price(77L, request, "quote", "token");

        assertEquals(500L, result.snapshot().payableFee());
        assertEquals(550L, result.snapshot().goodsFee());
        assertEquals(30L, result.snapshot().discountFee());
        assertEquals(20L, result.snapshot().pointsFee());
        CheckoutQuoteSnapshot.Shop quotedShopTwo = result.snapshot().shops().get(0);
        CheckoutQuoteSnapshot.Shop quotedShopOne = result.snapshot().shops().get(1);
        assertEquals("2", quotedShopTwo.shopId());
        assertEquals("1", quotedShopOne.shopId());
        assertEquals(20L, quotedShopTwo.discountFee());
        assertEquals(11L, quotedShopTwo.pointsFee());
        assertEquals(269L, quotedShopTwo.payableFee());
        assertEquals("44", quotedShopTwo.items().get(0).platformCouponInstanceId());
        assertEquals(20L, quotedShopTwo.items().get(0).platformCouponFee());
        assertEquals(10L, quotedShopOne.discountFee());
        assertEquals(9L, quotedShopOne.pointsFee());
        assertEquals(231L, quotedShopOne.payableFee());
        assertEquals("33", quotedShopOne.items().get(0).shopCouponInstanceId());
        assertEquals(10L, quotedShopOne.items().get(0).shopCouponFee());

        var requestCaptor = org.mockito.ArgumentCaptor.forClass(MarketingCouponQuoteRequest.class);
        verify(couponFeignClient).preview(requestCaptor.capture());
        assertEquals(List.of(2002L, 1001L), requestCaptor.getValue().lines().stream()
                .map(com.mall4j.cloud.api.multishop.dto.MarketingCouponLine::skuId).toList());
        verify(pointsFeignClient).preview(argThat(preview -> preview.postCouponGoodsFee() == 520L));
    }

    private static Map<String,Object> emptyCouponQuote() {
        return Map.ofEntries(Map.entry("discountFee",0L),Map.entry("discountByShop",Map.of()),Map.entry("shopCouponFeeByShop",Map.of()),
                Map.entry("platformCouponFeeByShop",Map.of()),Map.entry("shopCouponDiscountByLine",Map.of()),
                Map.entry("platformCouponDiscountByLine",Map.of()),Map.entry("shopEligibleByLine",Map.of()),
                Map.entry("platformEligibleByLine",Map.of()),Map.entry("discountByCouponInstance",Map.of()),
                Map.entry("selectedCoupons",List.of()),Map.entry("availableCoupons",List.of()));
    }

    @Test
    void invoiceErrorsIdentifyTheMissingField() {
        CheckoutQuoteRequest request = request(List.of("11"));
        request.setInvoice(java.util.Map.of("type", "VAT", "title", "鑫动商城"));

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.price(77L, request, "quote", "token"));

        assertEquals("INVOICE_FIELD_INVALID", error.getReason());
        @SuppressWarnings("unchecked")
        java.util.Map<String, String> fieldErrors = (java.util.Map<String, String>) error.getData().details().get("fieldErrors");
        assertEquals("请填写纳税人识别号", fieldErrors.get("invoice.taxNumber"));
        verifyNoInteractions(shopCartFeignClient, productFeignClient, shopCartAdapter);
    }

    private CheckoutQuoteRequest request(List<String> cartIds) {
        CheckoutQuoteRequest request = new CheckoutQuoteRequest();
        request.setAddressId("9");
        request.setCartItemIds(cartIds);
        return request;
    }

    private BuyNowQuoteRequest buyNowRequest(String skuId, long count) {
        BuyNowQuoteRequest request = new BuyNowQuoteRequest();
        request.setSkuId(skuId);
        request.setCount(count);
        request.setAddressId("9");
        return request;
    }

    private SkuVO sku(long skuId, long spuId, String name) {
        SkuVO sku = new SkuVO();
        sku.setSkuId(skuId);
        sku.setSpuId(spuId);
        sku.setSkuName(name);
        sku.setStatus(1);
        sku.setImgUrl("https://assets.example.test/sku.jpg");
        return sku;
    }

    private EsProductBO productDetail(long spuId, long shopId, String name, String shopName) {
        EsProductBO detail = new EsProductBO();
        detail.setSpuId(spuId);
        detail.setShopId(shopId);
        detail.setSpuName(name);
        detail.setShopName(shopName);
        detail.setMainImgUrl("https://assets.example.test/spu.jpg");
        return detail;
    }

    private ShopCartItemVO cartItem(long cartId, long spuId, long skuId, long shopId, int count) {
        skuShops.put(skuId, shopId);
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
        productFacts.add(result);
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
