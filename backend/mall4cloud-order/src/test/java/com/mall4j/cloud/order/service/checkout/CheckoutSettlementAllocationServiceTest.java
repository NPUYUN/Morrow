package com.mall4j.cloud.order.service.checkout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.multishop.feign.ShopHeadInfoFeignClient;
import com.mall4j.cloud.api.product.feign.SpuFeignClient;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.model.OrderItem;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.springframework.test.util.ReflectionTestUtils;

class CheckoutSettlementAllocationServiceTest {
    @Test
    void purchasePolicySnapshotRequiresServerProductAndShopPromiseAndIsExplicitlyVersioned() throws Exception {
        AtomicReference<SpuVO> productValue = new AtomicReference<>();
        SpuFeignClient productClient = (SpuFeignClient) Proxy.newProxyInstance(SpuFeignClient.class.getClassLoader(),
                new Class<?>[]{SpuFeignClient.class}, (proxy, method, args) -> {
                    if ("consumerPolicy".equals(method.getName())) return ServerResponseEntity.success(productValue.get());
                    return null;
                });
        ShopHeadInfoFeignClient shopClient = (ShopHeadInfoFeignClient) Proxy.newProxyInstance(ShopHeadInfoFeignClient.class.getClassLoader(),
                new Class<?>[]{ShopHeadInfoFeignClient.class}, (proxy, method, args) -> {
                    if ("getShopHeadInfo".equals(method.getName())) return ServerResponseEntity.success(Map.of(
                            "shopId", "200", "servicePromises", List.of(Map.of("code", "RETURN_7D"))));
                    return null;
                });
        CheckoutSettlementAllocationService service = new CheckoutSettlementAllocationService(null, null, null, null);
        ReflectionTestUtils.setField(service, "spuFeignClient", productClient);
        ReflectionTestUtils.setField(service, "shopHeadInfoFeignClient", shopClient);
        OrderItem item = item(22L); item.setSpuId(401L);
        SpuVO product = new SpuVO(); product.setSpuId(401L); product.setShopId(200L); product.setSupportsSevenDay(true);
        productValue.set(product);

        JsonNode snapshot = new ObjectMapper().readTree(service.captureReturnPolicy(item, 200L, 1));

        assertEquals(1, snapshot.path("version").asInt());
        assertEquals("SERVER_PURCHASE_POLICY", snapshot.path("source").asText());
        assertTrue(snapshot.path("evidenceComplete").asBoolean());
        assertTrue(snapshot.path("effective").asBoolean());
        assertTrue(snapshot.path("exclusions").isEmpty());
        assertTrue(snapshot.path("capturedAt").isTextual());

        product.setSupportsSevenDay(false);
        productValue.set(product);
        JsonNode excluded = new ObjectMapper().readTree(service.captureReturnPolicy(item, 200L, 1));
        assertFalse(excluded.path("effective").asBoolean());
        product.setSupportsSevenDay(true); productValue.set(product);
        JsonNode virtualDelivery = new ObjectMapper().readTree(service.captureReturnPolicy(item, 200L, 3));
        assertFalse(virtualDelivery.path("effective").asBoolean());
        assertEquals("VIRTUAL_DELIVERY", virtualDelivery.path("exclusions").get(0).asText());
    }

    @Test
    void largestRemainderKeepsExactIntegerFenAndStableTieBreak() {
        OrderItem late = item(22L);
        OrderItem early = item(11L);
        OrderItem last = item(33L);

        Map<Long, Long> allocation = CheckoutSettlementAllocationService.allocateGoodsFee(100,
                List.of(new CheckoutSettlementAllocationService.LineBasis(late, 100),
                        new CheckoutSettlementAllocationService.LineBasis(last, 100),
                        new CheckoutSettlementAllocationService.LineBasis(early, 100)));

        assertEquals(34L, allocation.get(11L));
        assertEquals(33L, allocation.get(22L));
        assertEquals(33L, allocation.get(33L));
        assertEquals(100L, allocation.values().stream().mapToLong(Long::longValue).sum());
    }

    @Test
    void discountAllocationCannotExceedGoodsOrInventMoney() {
        Map<Long, Long> allocation = CheckoutSettlementAllocationService.allocateGoodsFee(27_800,
                List.of(new CheckoutSettlementAllocationService.LineBasis(item(1L), 19_900),
                        new CheckoutSettlementAllocationService.LineBasis(item(2L), 10_000)));
        assertEquals(27_800L, allocation.values().stream().mapToLong(Long::longValue).sum());
        assertEquals(0L, CheckoutSettlementAllocationService.allocateGoodsFee(0,
                List.of(new CheckoutSettlementAllocationService.LineBasis(item(3L), 0))).get(3L));
        assertThrows(IllegalArgumentException.class, () -> CheckoutSettlementAllocationService.allocateGoodsFee(101,
                List.of(new CheckoutSettlementAllocationService.LineBasis(item(4L), 100))));
    }

    @Test
    void couponAndPointsSplitsUseEligibleBasesAndPersistedItemIdTieBreak() {
        var first=item(10L);var second=item(20L);var excluded=item(30L);
        var lines=List.of(new CheckoutSettlementAllocationService.LineBasis(first,quoteLine(100,80),100),
                new CheckoutSettlementAllocationService.LineBasis(second,quoteLine(50,50),50),
                new CheckoutSettlementAllocationService.LineBasis(excluded,quoteLine(0,0),0));

        Map<Long,Long> shopCoupon=CheckoutSettlementAllocationService.allocateByBasis(5,lines,
                CheckoutSettlementAllocationService.LineBasis::shopCouponBasis);
        Map<Long,Long> points=CheckoutSettlementAllocationService.allocateByBasis(3,lines,
                line->line.grossFee()-shopCoupon.get(line.orderItem().getOrderItemId()));

        assertEquals(Map.of(10L,3L,20L,2L,30L,0L),shopCoupon);
        assertEquals(3L,points.values().stream().mapToLong(Long::longValue).sum());
        assertEquals(0L,shopCoupon.get(30L));
    }

    private OrderItem item(Long id) {
        OrderItem item = new OrderItem(); item.setOrderItemId(id); return item;
    }

    private com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot.Item quoteLine(long shopEligible,long platformEligible) {
        return new com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot.Item(null,"1","1","name","sku","https://test.invalid/item",1,100,100,null,"BASE",
                shopEligible,platformEligible,null,null,0,0);
    }
}
