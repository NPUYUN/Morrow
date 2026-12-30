package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.order.bo.OrderStatusBO;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.product.dto.SkuStockLockDTO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.product.mapper.ProductReviewMapper;
import com.mall4j.cloud.product.mapper.SkuMapper;
import com.mall4j.cloud.product.mapper.SkuStockLockMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.mapper.StockLedgerMapper;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.model.SkuStockLock;
import com.mall4j.cloud.product.model.SkuStockLockBatch;
import com.mall4j.cloud.product.model.SpuExtension;
import com.mall4j.cloud.product.model.SpuReviewState;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.messaging.Message;

import java.util.List;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SkuStockLockServiceImplTest {
    private SkuStockLockServiceImpl service;
    private SkuStockLockMapper lockMapper;
    private SkuStockMapper stockMapper;
    private SpuExtensionMapper spuMapper;
    private StockLedgerMapper ledgerMapper;
    private OrderFeignClient orderFeignClient;
    private ProductReviewMapper productReviewMapper;
    private SkuMapper skuMapper;
    private RocketMQTemplate stockMqTemplate;

    @BeforeEach
    void setUp() {
        service = new SkuStockLockServiceImpl();
        lockMapper = mock(SkuStockLockMapper.class);
        stockMapper = mock(SkuStockMapper.class);
        spuMapper = mock(SpuExtensionMapper.class);
        ledgerMapper = mock(StockLedgerMapper.class);
        orderFeignClient = mock(OrderFeignClient.class);
        productReviewMapper = mock(ProductReviewMapper.class);
        skuMapper = mock(SkuMapper.class);
        stockMqTemplate = mock(RocketMQTemplate.class);
        ReflectionTestUtils.setField(service, "skuStockLockMapper", lockMapper);
        ReflectionTestUtils.setField(service, "skuStockMapper", stockMapper);
        ReflectionTestUtils.setField(service, "spuExtensionMapper", spuMapper);
        ReflectionTestUtils.setField(service, "stockLedgerMapper", ledgerMapper);
        ReflectionTestUtils.setField(service, "orderFeignClient", orderFeignClient);
        ReflectionTestUtils.setField(service, "productReviewMapper", productReviewMapper);
        ReflectionTestUtils.setField(service, "skuMapper", skuMapper);
        ReflectionTestUtils.setField(service, "stockMqTemplate", stockMqTemplate);
    }

    @Test
    void newReservationRejectsUnapprovedOrOffShelfProductBeforeChangingInventory() {
        prepareNewClaim();
        SpuReviewState product = saleableProduct(); product.setReviewStatus("PENDING");
        when(productReviewMapper.getStateForUpdate(701L)).thenReturn(product);

        assertThrows(Mall4cloudException.class,
                () -> service.lock(List.of(new SkuStockLockDTO(701L, 801L, 501L, 1))));

        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper, stockMqTemplate, skuMapper);
        product.setReviewStatus("APPROVED"); product.setStatus(0);
        assertThrows(Mall4cloudException.class,
                () -> service.lock(List.of(new SkuStockLockDTO(701L, 801L, 501L, 1))));
        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper, stockMqTemplate, skuMapper);
    }

    @Test
    void newReservationRejectsDisabledSkuUnderProductLock() {
        prepareNewClaim();
        when(productReviewMapper.getStateForUpdate(701L)).thenReturn(saleableProduct());
        SkuVO sku = new SkuVO(); sku.setSkuId(801L); sku.setSpuId(701L); sku.setStatus(-1);
        when(skuMapper.getSkuBySkuIdForUpdate(801L)).thenReturn(sku);

        assertThrows(Mall4cloudException.class,
                () -> service.lock(List.of(new SkuStockLockDTO(701L, 801L, 501L, 1))));

        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper, stockMqTemplate);
    }

    @Test
    void saleableProductAndSkuAreLockedBeforeSingleTableInventoryReservation() {
        prepareNewClaim();
        when(productReviewMapper.getStateForUpdate(701L)).thenReturn(saleableProduct());
        SkuVO sku = new SkuVO(); sku.setSkuId(801L); sku.setSpuId(701L); sku.setStatus(1);
        when(skuMapper.getSkuBySkuIdForUpdate(801L)).thenReturn(sku);
        when(stockMapper.getBySkuIdForUpdate(801L)).thenReturn(stock(801L, 3, 0, 3, 1));
        when(stockMapper.reserveByOrder(801L, 1)).thenReturn(1);
        SpuExtension extension = new SpuExtension(); extension.setSpuId(701L);
        when(spuMapper.getBySpuIdForUpdate(701L)).thenReturn(extension);
        when(spuMapper.reserveByOrder(701L, 1)).thenReturn(1);
        when(ledgerMapper.insertEvent(anyLong(), anyString(), anyString(), anyInt(), anyInt(), anyInt(),
                anyInt(), anyString())).thenReturn(1);
        SendResult sent = new SendResult(); sent.setSendStatus(SendStatus.SEND_OK);
        when(stockMqTemplate.syncSend(anyString(), any(Message.class), anyLong(), anyInt())).thenReturn(sent);

        service.lock(List.of(new SkuStockLockDTO(701L, 801L, 501L, 1)));

        var order = inOrder(productReviewMapper, skuMapper, stockMapper);
        order.verify(productReviewMapper).getStateForUpdate(701L);
        order.verify(skuMapper).getSkuBySkuIdForUpdate(801L);
        order.verify(stockMapper).getBySkuIdForUpdate(801L);
        order.verify(stockMapper).reserveByOrder(801L, 1);
    }

    @Test
    void sameOrderSamePayloadReplayDoesNotReserveInventoryAgain() {
        SkuStockLockBatch claim = batch(501L, 0, hash("701:801:1;"));
        SkuStockLock reservation = lock(501L, 801L, 701L, 1, 0);
        when(lockMapper.insertBatchClaimForReservation(501L, hash("701:801:1;")))
                .thenThrow(new DuplicateKeyException("synthetic duplicate order claim"));
        when(lockMapper.getBatchForUpdate(501L)).thenReturn(claim);
        when(lockMapper.listByOrderIdsForUpdate(List.of(501L))).thenReturn(List.of(reservation));

        service.lock(List.of(new SkuStockLockDTO(701L, 801L, 501L, 1)));

        verify(lockMapper).insertBatchClaimForReservation(501L, hash("701:801:1;"));
        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper, skuMapper, productReviewMapper, stockMqTemplate);
    }

    @Test
    void reservationOrderMutexIsTakenBeforeClaimAndReleasedAfterCompletion() {
        SkuStockLockBatch claim = batch(501L, 0, hash("701:801:1;"));
        when(lockMapper.acquireReservationOrderLock(501L, 30)).thenReturn(1);
        when(lockMapper.insertBatchClaimForReservation(501L, hash("701:801:1;")))
                .thenThrow(new DuplicateKeyException("synthetic duplicate order claim"));
        when(lockMapper.releaseReservationOrderLock(501L)).thenReturn(1);
        when(lockMapper.getBatchForUpdate(501L)).thenReturn(claim);
        when(lockMapper.listByOrderIdsForUpdate(List.of(501L))).thenReturn(List.of(lock(501L, 801L, 701L, 1, 0)));
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.lock(List.of(new SkuStockLockDTO(701L, 801L, 501L, 1)));

            var order = inOrder(lockMapper);
            order.verify(lockMapper).acquireReservationOrderLock(501L, 30);
            order.verify(lockMapper).insertBatchClaimForReservation(501L, hash("701:801:1;"));
            var synchronizations = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, synchronizations.size());
            synchronizations.get(0).afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
            verify(lockMapper).releaseReservationOrderLock(501L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void sameOrderDifferentPayloadConflictsBeforeInventoryMutation() {
        SkuStockLockBatch claim = batch(501L, 0, hash("701:801:1;"));
        when(lockMapper.insertBatchClaimForReservation(501L, hash("701:801:2;")))
                .thenThrow(new DuplicateKeyException("synthetic duplicate order claim"));
        when(lockMapper.getBatchForUpdate(501L)).thenReturn(claim);
        when(lockMapper.listByOrderIdsForUpdate(List.of(501L))).thenReturn(List.of(lock(501L, 801L, 701L, 1, 0)));

        assertThrows(Mall4cloudException.class,
                () -> service.lock(List.of(new SkuStockLockDTO(701L, 801L, 501L, 2))));

        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper, skuMapper, productReviewMapper, stockMqTemplate);
    }

    private void prepareNewClaim() {
        SkuStockLockBatch claim = batch(501L, 0, null);
        when(lockMapper.insertBatchClaimForReservation(eq(501L), anyString())).thenAnswer(invocation -> {
            claim.setPayloadHash(invocation.getArgument(1)); return 1;
        });
        when(lockMapper.getBatchForUpdate(501L)).thenReturn(claim);
        when(lockMapper.listByOrderIdsForUpdate(List.of(501L))).thenReturn(List.of());
    }

    private SpuReviewState saleableProduct() {
        SpuReviewState product = new SpuReviewState();
        product.setSpuId(701L); product.setShopId(901L);
        product.setReviewStatus("APPROVED"); product.setStatus(1); product.setVersion(1);
        return product;
    }

    @Test
    void missingOrderStatusNeverReleasesReservation() {
        when(orderFeignClient.getOrdersStatus(List.of(500L))).thenReturn(ServerResponseEntity.success(List.of()));

        assertThrows(Mall4cloudException.class, () -> service.unlockStock(List.of(500L)));

        verifyNoInteractions(lockMapper, stockMapper, spuMapper, ledgerMapper);
    }

    @Test
    void explicitNotCreatedOrderStatusCanReleaseReservationClaim() {
        OrderStatusBO notCreated = new OrderStatusBO();
        notCreated.setOrderId(501L);
        notCreated.setStatus(null);
        when(orderFeignClient.getOrdersStatus(List.of(501L)))
                .thenReturn(ServerResponseEntity.success(List.of(notCreated)));
        when(lockMapper.getBatchForUpdate(501L)).thenReturn(batch(501L, 0, "hash"));
        when(lockMapper.listByOrderIdsForUpdate(List.of(501L))).thenReturn(List.of());

        service.unlockStock(List.of(501L));

        verify(lockMapper).insertBatchClaim(501L, null);
        verify(lockMapper).listByOrderIdsForUpdate(List.of(501L));
        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper);
    }

    @Test
    void unpaidPendingReservationRejectsEarlyCancelMessageThenClosedRedeliveryReleasesExactlyOnce() {
        OrderStatusBO order = new OrderStatusBO(); order.setOrderId(501L); order.setStatus(1);
        when(orderFeignClient.getOrdersStatus(List.of(501L))).thenReturn(ServerResponseEntity.success(List.of(order)));
        when(lockMapper.countPendingByOrderIds(List.of(501L))).thenReturn(1);

        assertThrows(Mall4cloudException.class, () -> service.unlockStock(List.of(501L)));
        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper);
        verify(lockMapper, never()).insertBatchClaim(anyLong(), any());

        order.setStatus(6);
        SkuStockLockBatch claim = batch(501L, 0, "hash");
        SkuStockLock reservation = lock(501L, 801L, 701L, 2, 0);
        when(lockMapper.getBatchForUpdate(501L)).thenReturn(claim);
        when(lockMapper.listByOrderIdsForUpdate(List.of(501L))).thenReturn(List.of(reservation));
        when(lockMapper.updateBatchStatus(501L, 0, -1)).thenAnswer(call -> { claim.setStatus(-1); return 1; });
        when(lockMapper.updateStatusById(901L, 0, -1)).thenAnswer(call -> { reservation.setStatus(-1); return 1; });
        SkuStock inventory = stock(801L, 8, 2, 6, 5);
        when(stockMapper.getBySkuIdForUpdate(801L)).thenReturn(inventory);
        when(stockMapper.releaseReservation(801L, 2)).thenReturn(1);
        SpuExtension extension = new SpuExtension(); extension.setSpuId(701L);
        when(spuMapper.getBySpuIdForUpdate(701L)).thenReturn(extension);
        when(spuMapper.releaseReservation(701L, 2)).thenReturn(1);
        when(ledgerMapper.insertEvent(anyLong(), anyString(), anyString(), anyInt(), anyInt(), anyInt(),
                anyInt(), anyString())).thenReturn(1);

        service.unlockStock(List.of(501L));
        service.unlockStock(List.of(501L));

        assertEquals(8, inventory.getStock()); assertEquals(0, inventory.getLockStock());
        assertEquals(8, inventory.getActualStock());
        verify(stockMapper, times(1)).releaseReservation(801L, 2);
        verify(spuMapper, times(1)).releaseReservation(701L, 2);
        verify(ledgerMapper, times(1)).insertEvent(eq(801L), eq("501"), eq("RELEASE"), eq(0), eq(-2),
                eq(8), eq(0), anyString());
    }

    @Test
    void mixedClosedAndStillUnpaidPendingOrdersRetryBeforeChangingAnyStock() {
        OrderStatusBO closed = new OrderStatusBO(); closed.setOrderId(501L); closed.setStatus(6);
        OrderStatusBO unpaid = new OrderStatusBO(); unpaid.setOrderId(502L); unpaid.setStatus(1);
        when(orderFeignClient.getOrdersStatus(List.of(501L, 502L)))
                .thenReturn(ServerResponseEntity.success(List.of(closed, unpaid)));
        when(lockMapper.countPendingByOrderIds(List.of(502L))).thenReturn(1);

        assertThrows(Mall4cloudException.class, () -> service.unlockStock(List.of(501L, 502L)));

        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper);
        verify(lockMapper, never()).insertBatchClaim(anyLong(), any());
        verify(lockMapper, never()).updateStatusById(anyLong(), anyInt(), anyInt());
    }

    @Test
    void unpaidWithoutPendingReservationAndPaidOrdersNeverHaveTheirInventoryReleased() {
        OrderStatusBO unpaid = new OrderStatusBO(); unpaid.setOrderId(501L); unpaid.setStatus(1);
        OrderStatusBO paid = new OrderStatusBO(); paid.setOrderId(502L); paid.setStatus(2);
        when(orderFeignClient.getOrdersStatus(List.of(501L, 502L)))
                .thenReturn(ServerResponseEntity.success(List.of(unpaid, paid)));
        when(lockMapper.countPendingByOrderIds(List.of(501L))).thenReturn(0);

        service.unlockStock(List.of(501L, 502L));

        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper);
        verify(lockMapper, never()).insertBatchClaim(anyLong(), any());
        verify(lockMapper, never()).updateStatusById(anyLong(), anyInt(), anyInt());
    }

    @Test
    void paymentAfterReleaseIsReportedWithoutRestoringOrConsumingStock() {
        when(lockMapper.getBatchForUpdate(501L)).thenReturn(batch(501L, -1, "hash"));
        when(lockMapper.listByOrderIdsForUpdate(List.of(501L))).thenReturn(List.of(lock(501L, 801L, 701L, 2, -1)));

        String status = service.consumeStock(List.of(501L)).getOrders().get(0).getStatus();

        assertEquals("PAYMENT_AFTER_RELEASE", status);
        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper);
        verify(lockMapper, never()).updateStatusById(anyLong(), anyInt(), anyInt());
    }

    @Test
    void repeatedSettlementConsumesReservationOnceAndKeepsAvailableStockUntouched() {
        when(lockMapper.getBatchForUpdate(502L)).thenReturn(batch(502L, 0, "hash"));
        when(lockMapper.listByOrderIdsForUpdate(List.of(502L))).thenReturn(List.of(lock(502L, 802L, 702L, 2, 0)));
        when(lockMapper.updateBatchStatus(502L, 0, 1)).thenReturn(1);
        when(lockMapper.updateStatusById(901L, 0, 1)).thenReturn(1);
        SkuStock stock = stock(802L, 8, 2, 6, 5);
        when(stockMapper.getBySkuIdForUpdate(802L)).thenReturn(stock);
        when(stockMapper.consumeReservation(802L, 2)).thenReturn(1);
        SpuExtension extension = new SpuExtension(); extension.setSpuId(702L);
        when(spuMapper.getBySpuIdForUpdate(702L)).thenReturn(extension);
        when(spuMapper.consumeReservation(702L, 2)).thenReturn(1);
        when(ledgerMapper.insertEvent(anyLong(), anyString(), anyString(), anyInt(), anyInt(), anyInt(),
                anyInt(), anyString())).thenReturn(1);

        String status = service.consumeStock(List.of(502L)).getOrders().get(0).getStatus();

        assertEquals("CONSUMED", status);
        assertEquals(6, stock.getStock());
        assertEquals(6, stock.getActualStock());
        assertEquals(0, stock.getLockStock());
        verify(stockMapper).consumeReservation(802L, 2);
        verify(stockMapper, never()).releaseReservation(anyLong(), anyInt());
        verify(stockMapper, never()).reserveByOrder(anyLong(), anyInt());
    }

    @Test
    void duplicateSuccessfulSettlementReturnsAlreadyConsumedWithoutAnotherMutation() {
        when(lockMapper.getBatchForUpdate(503L)).thenReturn(batch(503L, 1, "hash"));
        when(lockMapper.listByOrderIdsForUpdate(List.of(503L))).thenReturn(List.of(lock(503L, 803L, 703L, 1, 1)));

        String status = service.consumeStock(List.of(503L)).getOrders().get(0).getStatus();

        assertEquals("ALREADY_CONSUMED", status);
        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper);
        verify(lockMapper, never()).updateStatusById(anyLong(), anyInt(), anyInt());
    }

    private SkuStockLockBatch batch(Long orderId, int status, String hash) {
        SkuStockLockBatch batch = new SkuStockLockBatch();
        batch.setOrderId(orderId); batch.setStatus(status); batch.setPayloadHash(hash);
        return batch;
    }

    private SkuStockLock lock(Long orderId, Long skuId, Long spuId, int count, int status) {
        SkuStockLock lock = new SkuStockLock();
        lock.setId(901L); lock.setOrderId(orderId); lock.setSkuId(skuId); lock.setSpuId(spuId);
        lock.setCount(count); lock.setStatus(status);
        return lock;
    }

    private SkuStock stock(Long skuId, int actual, int reserved, int available, int version) {
        SkuStock stock = new SkuStock();
        stock.setSkuId(skuId); stock.setActualStock(actual); stock.setLockStock(reserved);
        stock.setStock(available); stock.setVersion(version);
        return stock;
    }

    private String hash(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
