package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.feign.CheckoutPaymentFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.product.feign.SkuStockLockFeignClient;
import com.mall4j.cloud.api.user.dto.PointsReservationLineDTO;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.order.vo.UserAddrVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteRequest;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderSettlementSnapshot;
import com.mall4j.cloud.order.service.CommercialSettlementService;
import com.mall4j.cloud.order.service.MarketingSettlementService;
import com.mall4j.cloud.order.service.OrderAddrService;
import com.mall4j.cloud.order.service.OrderService;
import com.mall4j.cloud.api.product.vo.CommercialPrice;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutReplacementPriceRegressionTest {
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private ReplacementRecoveryJournal recovery;
    @Mock private JdbcTemplate commercialJdbc;
    @Mock private CheckoutPaymentFeignClient recoveryPayments;
    @Mock private UserAddrFeignClient userAddrFeignClient;
    @Mock private OrderService orderService;
    @Mock private CheckoutQuoteFactory quoteFactory;
    @Mock private CheckoutPricingService pricingService;
    @Mock private CheckoutSettlementAllocationService settlementAllocationService;
    @Mock private CommercialSettlementService commercialSettlement;
    @Mock private OrderAddrService orderAddrService;
    @Mock private PointsFeignClient pointsFeignClient;
    @Mock private CouponFeignClient couponFeignClient;
    @Mock private MarketingSettlementService marketingSettlementService;
    @Mock private SkuStockLockFeignClient skuStockLockFeignClient;
    @Mock private ObjectMapper objectMapper;
    @Mock private FreightPricingService freightPricing;
    @InjectMocks private CheckoutCommitService service;

    @Test
    void replacementCommitCarriesNewQuoteAndSourceGroupIntoCommercialReservation() throws Exception {
        CheckoutQuoteSnapshot replacement = snapshot("q-replacement", 1, 450);
        arrange(replacement);

        var result = service.commit(7L, "q-replacement", "client-replacement-key-0001");

        assertEquals("PENDING", result.status());
        assertEquals(CheckoutCommitService.stablePaymentGroupId("q-replacement"), result.paymentGroupId());
        verify(commercialSettlement).reserve(7L, CheckoutCommitService.stablePaymentGroupId("q-replacement"),
                "source-group", replacement, List.of(101L));
        verify(checkoutMapper).deactivatePaymentGroupOrders("source-group", List.of(101L));
    }

    @Test
    void replacementWithChangedSkuQuantityIsRejectedBeforeCommercialReservation() throws Exception {
        CheckoutQuoteSnapshot changed = snapshot("q-replacement", 2, 900);
        arrange(changed);

        CheckoutException error = assertThrows(CheckoutException.class,
                () -> service.commit(7L, "q-replacement", "client-replacement-key-0001"));

        assertEquals("PRICE_CHANGED", error.getReason());
        verify(commercialSettlement, never()).reserve(anyLong(), anyString(), any(), any(), anyList());
        verify(checkoutMapper, never()).insertPaymentGroup(any());
        verify(orderAddrService, never()).save(any());
    }

    private void arrange(CheckoutQuoteSnapshot replacement) throws Exception {
        var quote = quote();
        var request = new CheckoutQuoteRequest();
        request.setAddressId("9");
        when(checkoutMapper.lockQuote("q-replacement", 7L)).thenReturn(quote);
        when(quoteFactory.readSnapshot("snapshot-json")).thenReturn(replacement);
        when(quoteFactory.readRequest("request-json")).thenReturn(request);
        when(checkoutMapper.lockPaymentGroup("source-group")).thenReturn(oldGroup());
        when(checkoutMapper.lockPaymentGroupOrderIds("source-group")).thenReturn(List.of(101L));
        var address = new UserAddrVO();
        address.setProvinceId(61L);
        when(userAddrFeignClient.getUserAddrByAddrId(9L)).thenReturn(ServerResponseEntity.success(address));
        when(orderService.getOrderByOrderIdAndUserId(101L, 7L)).thenReturn(order());
        var previous = new OrderSettlementSnapshot();
        previous.setGoodsFee(500L);
        previous.setPayableFee(500L);
        when(checkoutMapper.getOrderSettlementSnapshot(101L, 7L)).thenReturn(previous);
        when(commercialJdbc.queryForList(startsWith("SELECT order_item_id,sku_id"), eq(101L), eq(7L)))
                .thenReturn(List.of(Map.of("order_item_id", 701L, "sku_id", 1001L, "count", 1,
                        "price", 500L, "spu_total_amount", 500L)));
        lenient().when(pricingService.commercialPrice(7L, 1001L, replacement.shops().get(0).items().get(0).count(), List.of(701L)))
                .thenReturn(replacement.shops().get(0).items().get(0).commercialPrice());
        lenient().when(freightPricing.require(eq(1L), eq(61L), eq(replacement.shops().get(0).goodsFee()), any()))
                .thenReturn(new FreightPricingService.Result("AVAILABLE", 0L, null, replacement.shops().get(0).goodsFee(), null, 1, "61"));
        lenient().when(pricingService.replacementTerms(eq(7L), eq("source-group"), same(request), anyList())).thenReturn(replacement);
        lenient().when(checkoutMapper.updateUnpaidOrderTotal(eq(101L), eq(7L), eq(500L), eq(replacement.shops().get(0).payableFee()))).thenReturn(1);
        lenient().when(commercialJdbc.update(startsWith("UPDATE order_item SET price=?"), anyLong(), anyLong(), eq(101L), eq(7L), eq(1001L), eq(replacement.shops().get(0).items().get(0).count()))).thenReturn(1);
        lenient().when(settlementAllocationService.persistReplacement(7L, replacement, List.of(101L))).thenReturn(List.<PointsReservationLineDTO>of());
        lenient().when(checkoutMapper.markQuoteSubmitted("q-replacement", 7L)).thenReturn(1);
        lenient().when(objectMapper.writeValueAsString(any())).thenReturn("replacement-result-json");
        lenient().when(checkoutMapper.completeSubmission(7L, "client-replacement-key-0001", "replacement-result-json")).thenReturn(1);
    }

    private CheckoutQuoteSnapshot snapshot(String quoteId, int count, long unitPrice) {
        var commercial = new CommercialPrice("1001", "1", unitPrice, null, null, null, null, null,
                null, unitPrice, "BASE");
        var item = new CheckoutQuoteSnapshot.Item(null, "501", "1001", "synthetic item", "default", null,
                count, unitPrice, Math.multiplyExact(unitPrice, count), 5, "BASE", commercial);
        long goods = item.itemTotalFee();
        var freight = new CheckoutQuoteSnapshot.FreightBasis(1, "61", 450L, null, 0L);
        var shop = new CheckoutQuoteSnapshot.Shop("1", "synthetic shop", List.of(item), goods, 0, 0, 0,
                goods, 0, 0, freight);
        return new CheckoutQuoteSnapshot(quoteId, "token-1234567890123456", "9", List.of(), List.of(shop),
                goods, 0, 0, 0, goods, List.of(), 0, Map.of(), Map.of(), "REPLACEMENT", "source-group",
                List.of("101"), Instant.now().plusSeconds(600).toEpochMilli());
    }

    private CheckoutQuoteEntity quote() {
        var quote = new CheckoutQuoteEntity();
        quote.setQuoteId("q-replacement");
        quote.setUserId(7L);
        quote.setSubmitToken("token-1234567890123456");
        quote.setStatus("CREATED");
        quote.setExpiresAtEpochMs(Instant.now().plusSeconds(60).toEpochMilli());
        quote.setRequestJson("request-json");
        quote.setSnapshotJson("snapshot-json");
        return quote;
    }

    private CheckoutPaymentGroupVO oldGroup() {
        var group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId("source-group");
        group.setTradeId(42L);
        group.setUserId(7L);
        group.setStatus("REPLACED");
        group.setExpiresAtEpochMs(Instant.now().plusSeconds(600).toEpochMilli());
        return group;
    }

    private Order order() {
        var order = new Order();
        order.setOrderId(101L);
        order.setStatus(1);
        order.setIsPayed(0);
        order.setTotal(500L);
        order.setShopId(1L);
        return order;
    }
}
