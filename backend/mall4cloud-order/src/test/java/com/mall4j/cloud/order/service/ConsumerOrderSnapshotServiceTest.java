package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.model.*;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.vo.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConsumerOrderSnapshotServiceTest {
    private final CheckoutMapper checkout=mock(CheckoutMapper.class);
    private final ObjectMapper json=new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_EMPTY);
    private final ConsumerOrderSnapshotService service=new ConsumerOrderSnapshotService(checkout,json);
    private Order order;
    @BeforeEach void order() {
        org.springframework.test.util.ReflectionTestUtils.setField(service,"marketingJdbc",mock(org.springframework.jdbc.core.JdbcTemplate.class));
        order=new Order();order.setOrderId(900L);order.setUserId(7L);order.setShopId(10L);
    }
    private OrderSettlementSnapshot snapshot() {
        var s=new OrderSettlementSnapshot();s.setOrderId(900L);s.setUserId(7L);s.setShopId(10L);s.setSource("SERVER_CHECKOUT_SNAPSHOT");s.setQuoteId("quote_test");
        s.setGoodsFee(1000L);s.setDiscountFee(100L);s.setPointsFee(200L);s.setFreightFee(50L);s.setPayableFee(750L);return s;
    }
    @Test void legacyDetailsExposeUnknownSnapshotsWithReasonsAndNoLiveAddressIdentifiers() {
        var target=new OrderShopVO();var address=new OrderAddrVO();address.setOrderAddrId(22L);address.setConsignee("旧地址原文");target.setOrderAddr(address);
        target.setUpdateTime(new Date());target.setDeliveryType(1);service.enrich(target,order,7);
        var data=json.valueToTree(target);assertTrue(data.has("fees"));assertTrue(data.get("fees").isNull());assertTrue(data.get("invoice").isNull());
        assertTrue(data.get("remarks").isNull());assertFalse(data.get("unavailableReasons").get("fees").asText().isBlank());
        assertFalse(data.has("updateTime"));assertFalse(data.has("deliveryType"));assertFalse(data.get("orderAddr").has("addrId"));
        assertTrue(data.get("orderAddr").get("provinceId").isNull());assertFalse(data.get("orderAddr").get("unavailableReason").asText().isBlank());
    }
    @Test void readsServerFeeAndInvoiceSnapshotsWithoutUsingGoodsTotalAsPaidAmount() {
        when(checkout.getOrderSettlementSnapshot(900L,7L)).thenReturn(snapshot());
        var q=new CheckoutQuoteEntity();q.setUserId(7L);q.setRequestJson("{\"invoice\":{\"type\":\"ORDINARY\",\"title\":\"课程\",\"taxNumber\":\"TEST123\"},\"remarksByShop\":{\"10\":\"合成备注\"}}");
        when(checkout.getQuote("quote_test",7L)).thenReturn(q);
        var target=new OrderShopVO();service.enrich(target,order,7);assertEquals(750L,target.getFees().get("payableFee"));assertEquals("ORDINARY",target.getInvoice().get("type"));
        assertEquals("合成备注",target.getRemarks());assertNull(target.getActualTotal());assertTrue(target.getAllocations().isEmpty());assertTrue(target.getUnavailableReasons().containsKey("allocations"));
    }
    @Test void invalidArithmeticOrForeignSnapshotNeverBecomesDisplayableFees() {
        for(boolean foreign:List.of(false,true)) {
            var s=snapshot();if(foreign)s.setUserId(8L);else s.setPayableFee(751L);when(checkout.getOrderSettlementSnapshot(900L,7L)).thenReturn(s);
            var target=new OrderShopVO();service.enrich(target,order,7);assertNull(target.getFees());assertNull(target.getInvoice());
        }
        verify(checkout,never()).getQuote(anyString(),anyLong());
    }
    @Test void knownLineAmountsAreReturnedWhileUnrecordedSplitsAndRewardsStayNull() {
        when(checkout.getOrderSettlementSnapshot(900L,7L)).thenReturn(snapshot());
        var line=new OrderItemSettlementSnapshot();line.setOrderId(900L);line.setOrderItemId(11L);line.setUserId(7L);line.setShopId(10L);
        line.setQuoteId("quote_test");line.setSource("SERVER_CHECKOUT_SNAPSHOT");line.setQuantity(1);line.setGrossGoodsFee(1000L);line.setPaidGoodsFee(700L);
        when(checkout.getOrderItemSettlementSnapshots(900L,7L)).thenReturn(List.of(line));
        var item=new OrderItemVO();item.setOrderItemId(11L);item.setSkuId(55L);item.setCount(1);item.setSpuTotalAmount(1000L);
        var target=new OrderShopVO();target.setOrderItems(List.of(item));service.enrich(target,order,7);
        assertEquals(1,target.getAllocations().size());var value=target.getAllocations().get(0);assertEquals(700L,value.payableGoodsFee());
        assertNull(value.shopCouponFee());assertNull(value.pointsFee());assertNull(value.rewardPoints());
        var node=json.valueToTree(value);assertTrue(node.get("rewardPoints").isNull());assertFalse(node.get("unavailableReason").asText().isBlank());
    }
    @Test void missingOwnedQuoteDoesNotInventANoneInvoice() {
        when(checkout.getOrderSettlementSnapshot(900L,7L)).thenReturn(snapshot());var q=new CheckoutQuoteEntity();q.setUserId(8L);q.setRequestJson("{}");when(checkout.getQuote("quote_test",7L)).thenReturn(q);
        var target=new OrderShopVO();service.enrich(target,order,7);assertNotNull(target.getFees());assertNull(target.getInvoice());assertNull(target.getRemarks());
    }
}
