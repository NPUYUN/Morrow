package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.order.vo.ShopCartOrderMergerVO;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.order.dto.app.BuyNowQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutQuoteFactoryBuyNowTest {
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private CheckoutPricingService pricingService;
    @Spy private ObjectMapper objectMapper = new ObjectMapper();
    @InjectMocks private CheckoutQuoteFactory factory;

    @Test
    void persistsOriginalSkuInputAndFiveMinuteBuyNowSnapshotWithoutAllocations() throws Exception {
        BuyNowQuoteRequest request = new BuyNowQuoteRequest();
        request.setSkuId("1001");
        request.setCount(2L);
        request.setAddressId("9");
        CheckoutQuoteSnapshot.Item item = new CheckoutQuoteSnapshot.Item(null, "101", "1001", "course", "standard",
                "image", 2, 125L, 250L, 4, "BASE");
        CheckoutQuoteSnapshot.Shop shop = new CheckoutQuoteSnapshot.Shop("7", "shop", List.of(item), 250L,
                0, 0, 0, 250L);
        ShopCartOrderMergerVO merger = new ShopCartOrderMergerVO();
        merger.setUserAddr(new UserAddrVO());
        when(pricingService.priceBuyNow(eq(77L), same(request), anyString(), anyString())).thenAnswer(invocation ->
                new CheckoutPricingResult(new CheckoutQuoteSnapshot(invocation.getArgument(2), invocation.getArgument(3),
                        "9", List.of(), List.of(shop), 250L, 0, 0, 0, 250L, List.of(), 0, Map.of(),
                        Map.of("type", "NONE"), "BUY_NOW", null, List.of(), null), merger));

        var view = factory.createBuyNow(77L, request);

        ArgumentCaptor<CheckoutQuoteEntity> stored = ArgumentCaptor.forClass(CheckoutQuoteEntity.class);
        verify(checkoutMapper).insertQuote(stored.capture());
        CheckoutQuoteEntity row = stored.getValue();
        assertTrue(row.getRequestJson().contains("\"skuId\":\"1001\""));
        assertFalse(row.getRequestJson().contains("cartItemIds"));
        BuyNowQuoteRequest restoredInput = factory.readBuyNowRequest(row.getRequestJson());
        assertEquals("1001", restoredInput.getSkuId());
        assertEquals(2L, restoredInput.getCount());
        CheckoutQuoteSnapshot persisted = objectMapper.readValue(row.getSnapshotJson(), CheckoutQuoteSnapshot.class);
        assertEquals("BUY_NOW", persisted.quoteType());
        assertTrue(persisted.cartItemIds().isEmpty());
        assertNull(persisted.shops().get(0).items().get(0).cartItemId());
        assertTrue(view.allocations().isEmpty());
        long remainingMs = row.getExpiresAtEpochMs() - Instant.now().toEpochMilli();
        assertTrue(remainingMs > 4 * 60_000L && remainingMs <= 5 * 60_000L);
    }
}
