package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.order.bo.OrderStatusBO;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.product.mapper.SkuMapper;
import com.mall4j.cloud.product.mapper.SkuStockLockMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.mapper.StockLedgerMapper;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.model.SkuStockLock;
import com.mall4j.cloud.product.model.SkuStockLockBatch;
import com.mall4j.cloud.product.model.SpuExtension;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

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

    @BeforeEach
    void setUp() {
        service = new SkuStockLockServiceImpl();
        lockMapper = mock(SkuStockLockMapper.class);
        stockMapper = mock(SkuStockMapper.class);
        spuMapper = mock(SpuExtensionMapper.class);
        ledgerMapper = mock(StockLedgerMapper.class);
        orderFeignClient = mock(OrderFeignClient.class);
        ReflectionTestUtils.setField(service, "skuStockLockMapper", lockMapper);
        ReflectionTestUtils.setField(service, "skuStockMapper", stockMapper);
        ReflectionTestUtils.setField(service, "spuExtensionMapper", spuMapper);
        ReflectionTestUtils.setField(service, "stockLedgerMapper", ledgerMapper);
        ReflectionTestUtils.setField(service, "orderFeignClient", orderFeignClient);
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
}
