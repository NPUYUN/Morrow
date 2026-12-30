package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.api.multishop.feign.ShopHeadInfoFeignClient;
import com.mall4j.cloud.api.product.feign.SpuFeignClient;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.OrderItemMarketingAllocationMapper;
import com.mall4j.cloud.order.service.OrderItemService;
import com.mall4j.cloud.order.service.OrderService;
import io.seata.core.context.RootContext;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.cloud.openfeign.FeignClientProperties;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CheckoutPolicyReadConcurrencyTest {
    @Test
    void policyFeignTimeoutsBindToTheTwoOrderClientContexts() throws Exception {
        var environment = new StandardEnvironment();
        // Maven may leave the build profile token in the test resource. Resolve that
        // unrelated token before parsing the same YAML used by the application.
        String yaml;
        try (var input = new ClassPathResource("bootstrap.yml").getInputStream()) {
            yaml = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
                    .replace("@profiles.active@", "test");
        }
        var resource = new ByteArrayResource(yaml.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            @Override public String getFilename() { return "bootstrap.yml"; }
        };
        var sources = new YamlPropertySourceLoader().load("order-bootstrap", resource);
        sources.forEach(source -> environment.getPropertySources().addFirst(source));
        var properties = Binder.get(environment).bind("spring.cloud.openfeign.client", FeignClientProperties.class).get();
        for (String context : List.of("spu", "shopHeadInfo")) {
            var options = properties.getConfig().get(context);
            assertNotNull(options, context);
            assertEquals(1000, options.getConnectTimeout());
            assertEquals(2000, options.getReadTimeout());
        }
    }

    @Test
    void reusedWorkerDoesNotRetainRequestOrTransactionContext() throws Exception {
        var reads = new CheckoutPolicyReadExecutor(1, 1000);
        var request = new ServletRequestAttributes(new MockHttpServletRequest());
        var previousRequest = RequestContextHolder.getRequestAttributes();
        String previousXid = RootContext.getXID();
        try {
            if (previousXid != null) RootContext.unbind();
            RootContext.bind("first-xid");
            RequestContextHolder.setRequestAttributes(request);
            var first = reads.submit(() -> {
                assertNull(RequestContextHolder.getRequestAttributes());
                assertEquals("first-xid", RootContext.getXID());
                throw new IllegalStateException("read failed");
            });
            assertThrows(java.util.concurrent.ExecutionException.class, () -> first.get(3, TimeUnit.SECONDS));
            RootContext.unbind();
            RequestContextHolder.resetRequestAttributes();
            assertEquals("clean", reads.submit(() -> {
                assertNull(RootContext.getXID());
                assertNull(RequestContextHolder.getRequestAttributes());
                return "clean";
            }).get(3, TimeUnit.SECONDS));
        } finally {
            reads.shutdown();
            if (RootContext.getXID() != null) RootContext.unbind();
            if (previousXid != null) RootContext.bind(previousXid);
            if (previousRequest == null) RequestContextHolder.resetRequestAttributes();
            else RequestContextHolder.setRequestAttributes(previousRequest);
            request.requestCompleted();
        }
    }

    @Test
    void saturatedExecutorRejectsWithoutRunningOnTheCallerAndCancellationReleasesCapacity() throws Exception {
        var reads = new CheckoutPolicyReadExecutor(1, 1000);
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            Future<?> busy = reads.submit(() -> { started.countDown(); release.await(); return null; });
            assertTrue(started.await(3, TimeUnit.SECONDS));
            Future<?> queued = reads.submit(() -> null);
            assertThrows(RejectedExecutionException.class, () -> reads.submit(() -> fail("caller must not run")));
            queued.cancel(true);
            busy.cancel(true);
        } finally {
            release.countDown();
            reads.shutdown();
        }
        assertThrows(RejectedExecutionException.class, () -> reads.submit(() -> null));
    }

    @Test
    void slowReadIgnoringInterruptCannotHoldTheCommitOrProduceASnapshot() throws Exception {
        var product = mock(SpuFeignClient.class);
        var shop = mock(ShopHeadInfoFeignClient.class);
        var reads = new CheckoutPolicyReadExecutor(2, 150);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        SpuVO spu = new SpuVO(); spu.setSpuId(401L); spu.setShopId(200L); spu.setSupportsSevenDay(true);
        when(product.consumerPolicy(401L)).thenReturn(ServerResponseEntity.success(spu));
        when(shop.getShopHeadInfo("200", "401")).thenAnswer(call -> {
            started.countDown();
            while (release.getCount() != 0) {
                try { release.await(); } catch (InterruptedException ignored) { /* simulate an uninterruptible transport */ }
            }
            return ServerResponseEntity.success(Map.of("shopId", "200", "servicePromises", List.of()));
        });
        try {
            long begin = System.nanoTime();
            var failure = assertThrows(CheckoutException.class, () -> service(product, shop, reads).captureReturnPolicy(item(), 200L, 1));
            assertEquals("SERVICE_UNAVAILABLE", failure.getReason());
            assertTrue(started.await(1, TimeUnit.SECONDS));
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin) < 2000, "commit must leave the read deadline");
        } finally {
            release.countDown();
            reads.shutdown();
        }
    }

    @Test
    void productFailureCancelsTheOtherReadWithoutExposingTheRequest() throws Exception {
        var product = mock(SpuFeignClient.class);
        var shop = mock(ShopHeadInfoFeignClient.class);
        var reads = new CheckoutPolicyReadExecutor(2, 1000);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var request = new ServletRequestAttributes(new MockHttpServletRequest());
        var previous = RequestContextHolder.getRequestAttributes();
        when(shop.getShopHeadInfo("200", "401")).thenAnswer(call -> {
            assertNull(RequestContextHolder.getRequestAttributes());
            started.countDown();
            while (release.getCount() != 0) {
                try { release.await(); } catch (InterruptedException ignored) { /* transport may ignore cancellation */ }
            }
            return ServerResponseEntity.success(Map.of("shopId", "200", "servicePromises", List.of()));
        });
        when(product.consumerPolicy(401L)).thenAnswer(call -> {
            assertTrue(started.await(3, TimeUnit.SECONDS));
            throw new IllegalStateException("product unavailable");
        });
        try {
            RequestContextHolder.setRequestAttributes(request);
            var failure = assertThrows(CheckoutException.class,
                    () -> service(product, shop, reads).captureReturnPolicy(item(), 200L, 1));
            assertEquals("SERVICE_UNAVAILABLE", failure.getReason());
            assertSame(request, RequestContextHolder.getRequestAttributes());
        } finally {
            release.countDown();
            reads.shutdown();
            if (previous == null) RequestContextHolder.resetRequestAttributes();
            else RequestContextHolder.setRequestAttributes(previous);
            request.requestCompleted();
        }
    }

    @Test
    void saturatedPolicyReadFailsClosed() throws Exception {
        var reads = new CheckoutPolicyReadExecutor(1, 1000);
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            reads.submit(() -> { started.countDown(); release.await(); return null; });
            assertTrue(started.await(3, TimeUnit.SECONDS));
            reads.submit(() -> null);
            var failure = assertThrows(CheckoutException.class,
                    () -> service(mock(SpuFeignClient.class), mock(ShopHeadInfoFeignClient.class), reads).captureReturnPolicy(item(), 200L, 1));
            assertEquals("SERVICE_UNAVAILABLE", failure.getReason());
        } finally {
            release.countDown();
            reads.shutdown();
        }
    }

    @Test
    void repeatedSpuLinesReadPurchasePolicyOncePerChildOrder() {
        var product = mock(SpuFeignClient.class);
        var shop = mock(ShopHeadInfoFeignClient.class);
        var mapper = mock(CheckoutMapper.class);
        var orders = mock(OrderService.class);
        var items = mock(OrderItemService.class);
        var marketing = mock(OrderItemMarketingAllocationMapper.class);
        var service = new CheckoutSettlementAllocationService(mapper, orders, items, marketing);
        ReflectionTestUtils.setField(service, "spuFeignClient", product);
        ReflectionTestUtils.setField(service, "shopHeadInfoFeignClient", shop);
        Order order = new Order(); order.setShopId(200L); order.setDeliveryType(1);
        when(orders.getOrderByOrderIdAndUserId(300L, 100L)).thenReturn(order);
        OrderItem first = line(1, 11), second = line(2, 12);
        when(items.listOrderItemsByOrderId(300L)).thenReturn(List.of(first, second));
        when(mapper.insertOrderSettlementSnapshot(any())).thenReturn(1);
        when(mapper.insertOrderItemSettlementSnapshots(anyList())).thenReturn(2);
        when(marketing.insertBatch(anyList())).thenReturn(2);
        SpuVO spu = new SpuVO(); spu.setSpuId(401L); spu.setShopId(200L); spu.setSupportsSevenDay(true);
        when(product.consumerPolicy(401L)).thenReturn(ServerResponseEntity.success(spu));
        when(shop.getShopHeadInfo("200", "401")).thenReturn(ServerResponseEntity.success(
                Map.of("shopId", "200", "servicePromises", List.of(Map.of("code", "RETURN_7D")))));
        var lines = List.of(new CheckoutQuoteSnapshot.Item(null, "401", "11", "a", "a", "https://test.invalid", 1, 100, 100, 2, "BASE"),
                new CheckoutQuoteSnapshot.Item(null, "401", "12", "b", "b", "https://test.invalid", 1, 100, 100, 2, "BASE"));
        var shopQuote = new CheckoutQuoteSnapshot.Shop("200", "shop", lines, 200, 0, 0, 0, 200, 0, 0,
                new CheckoutQuoteSnapshot.FreightBasis(1, "1", 200, null, 0));
        var quote = new CheckoutQuoteSnapshot("quote", "token", "1", List.of(), List.of(shopQuote),
                200, 0, 0, 0, 200, List.of(), 0, Map.of(), Map.of(), "CART", null, List.of(), null);
        service.persist(100L, quote, List.of(300L));
        verify(product, times(1)).consumerPolicy(401L);
        verify(shop, times(1)).getShopHeadInfo("200", "401");
        verify(mapper).insertOrderItemSettlementSnapshots(argThat(rows -> rows.size() == 2
                && rows.get(0).getReturnPolicySnapshotJson().equals(rows.get(1).getReturnPolicySnapshotJson())));
    }

    private OrderItem line(long id, long sku) {
        OrderItem line = new OrderItem();
        line.setOrderItemId(id); line.setSpuId(401L); line.setSkuId(sku); line.setCount(1); line.setSpuTotalAmount(100L);
        return line;
    }

    @Test
    void comparePolicyReadLatencyWithTwentyAndFiftyIndependentCommits() throws Exception {
        for (int concurrency : new int[]{20, 50}) {
            long serial = measurePolicyReads(concurrency, false);
            long parallel = measurePolicyReads(concurrency, true);
            System.out.printf("POLICY_READ_SIMULATION concurrency=%d serialP95Ms=%d parallelP95Ms=%d%n",
                    concurrency, serial, parallel);
        }
    }

    private long measurePolicyReads(int concurrency, boolean parallel) throws Exception {
        SpuFeignClient product = mock(SpuFeignClient.class);
        ShopHeadInfoFeignClient shop = mock(ShopHeadInfoFeignClient.class);
        CheckoutPolicyReadExecutor reads = new CheckoutPolicyReadExecutor();
        var service = service(product, shop, parallel ? reads : null);
        SpuVO spu = new SpuVO();
        spu.setSpuId(401L); spu.setShopId(200L); spu.setSupportsSevenDay(true);
        when(product.consumerPolicy(401L)).thenAnswer(call -> {
            Thread.sleep(80);
            return ServerResponseEntity.success(spu);
        });
        when(shop.getShopHeadInfo("200", "401")).thenAnswer(call -> {
            Thread.sleep(80);
            return ServerResponseEntity.success(Map.of("shopId", "200", "servicePromises", List.of(Map.of("code", "RETURN_7D"))));
        });
        var workers = Executors.newFixedThreadPool(concurrency);
        CountDownLatch ready = new CountDownLatch(concurrency);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Long>> results = new ArrayList<>();
            for (int i = 0; i < concurrency; i++) results.add(workers.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                long begin = System.nanoTime();
                assertTrue(service.captureReturnPolicy(item(), 200L, 1).contains("\"effective\":true"));
                return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
            }));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            long[] elapsed = new long[concurrency];
            for (int i = 0; i < concurrency; i++) elapsed[i] = results.get(i).get(15, TimeUnit.SECONDS);
            verify(product, times(concurrency)).consumerPolicy(401L);
            verify(shop, times(concurrency)).getShopHeadInfo("200", "401");
            Arrays.sort(elapsed);
            return elapsed[(int) Math.ceil(concurrency * .95) - 1];
        } finally {
            start.countDown();
            workers.shutdownNow();
            reads.shutdown();
        }
    }

    @Test
    void independentPolicyReadsOverlapAndCarryTheTransactionAndRequestContext() throws Exception {
        SpuFeignClient product = mock(SpuFeignClient.class);
        ShopHeadInfoFeignClient shop = mock(ShopHeadInfoFeignClient.class);
        CheckoutPolicyReadExecutor reads = new CheckoutPolicyReadExecutor();
        CheckoutSettlementAllocationService service = service(product, shop, reads);
        CountDownLatch started = new CountDownLatch(2);
        AtomicReference<String> workerXid = new AtomicReference<>();
        AtomicReference<Object> workerRequest = new AtomicReference<>();
        SpuVO spu = new SpuVO();
        spu.setSpuId(401L); spu.setShopId(200L); spu.setSupportsSevenDay(true);
        when(product.consumerPolicy(401L)).thenAnswer(call -> {
            started.countDown();
            assertTrue(started.await(3, TimeUnit.SECONDS), "shop read must start before product read completes");
            return ServerResponseEntity.success(spu);
        });
        when(shop.getShopHeadInfo("200", "401")).thenAnswer(call -> {
            workerXid.set(RootContext.getXID());
            workerRequest.set(RequestContextHolder.getRequestAttributes());
            started.countDown();
            assertTrue(started.await(3, TimeUnit.SECONDS), "product read must start before shop read completes");
            return ServerResponseEntity.success(Map.of("shopId", "200", "servicePromises", List.of(Map.of("code", "RETURN_7D"))));
        });
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        String previousXid = RootContext.getXID();
        var previousRequest = RequestContextHolder.getRequestAttributes();
        try {
            if (previousXid != null) RootContext.unbind();
            RootContext.bind("test-checkout-xid");
            RequestContextHolder.setRequestAttributes(attributes);
            String policy = service.captureReturnPolicy(item(), 200L, 1);
            assertTrue(policy.contains("\"effective\":true"));
            assertEquals("test-checkout-xid", workerXid.get());
            assertNull(workerRequest.get(), "worker must not retain or forward the servlet request");
            assertEquals("test-checkout-xid", RootContext.getXID());
            assertSame(attributes, RequestContextHolder.getRequestAttributes());
            verify(product, times(1)).consumerPolicy(401L);
            verify(shop, times(1)).getShopHeadInfo("200", "401");
        } finally {
            reads.shutdown();
            if (RootContext.getXID() != null) RootContext.unbind();
            if (previousXid != null) RootContext.bind(previousXid);
            if (previousRequest == null) RequestContextHolder.resetRequestAttributes();
            else RequestContextHolder.setRequestAttributes(previousRequest);
            attributes.requestCompleted();
        }
    }

    @Test
    void failedShopReadCannotCreateAnUnverifiedPolicy() {
        SpuFeignClient product = mock(SpuFeignClient.class);
        ShopHeadInfoFeignClient shop = mock(ShopHeadInfoFeignClient.class);
        CheckoutPolicyReadExecutor reads = new CheckoutPolicyReadExecutor();
        SpuVO spu = new SpuVO();
        spu.setSpuId(401L); spu.setShopId(200L); spu.setSupportsSevenDay(true);
        when(product.consumerPolicy(401L)).thenReturn(ServerResponseEntity.success(spu));
        when(shop.getShopHeadInfo("200", "401")).thenThrow(new IllegalStateException("unavailable"));
        try {
            var failure = assertThrows(CheckoutException.class, () -> service(product, shop, reads).captureReturnPolicy(item(), 200L, 1));
            assertEquals("SERVICE_UNAVAILABLE", failure.getReason());
        } finally {
            reads.shutdown();
        }
    }

    private CheckoutSettlementAllocationService service(SpuFeignClient product, ShopHeadInfoFeignClient shop,
                                                        CheckoutPolicyReadExecutor reads) {
        var service = new CheckoutSettlementAllocationService(null, null, null, null);
        ReflectionTestUtils.setField(service, "spuFeignClient", product);
        ReflectionTestUtils.setField(service, "shopHeadInfoFeignClient", shop);
        ReflectionTestUtils.setField(service, "policyReads", reads);
        return service;
    }

    private OrderItem item() {
        OrderItem item = new OrderItem();
        item.setSpuId(401L);
        return item;
    }
}
