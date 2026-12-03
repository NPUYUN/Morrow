package com.mall4j.cloud.product.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.InventoryAdjustmentDTO;
import com.mall4j.cloud.product.mapper.InventoryMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.mapper.StockLedgerMapper;
import com.mall4j.cloud.product.model.InventoryAdjustmentClaim;
import com.mall4j.cloud.product.model.SkuOwner;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.model.SpuExtension;
import com.mall4j.cloud.product.vo.InventoryItemVO;
import com.mall4j.cloud.product.vo.InventoryPageVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InventoryServiceImplTest {
    private InventoryServiceImpl service;
    private InventoryMapper inventoryMapper;
    private SkuStockMapper stockMapper;
    private SpuExtensionMapper spuMapper;
    private StockLedgerMapper ledgerMapper;

    @BeforeEach
    void setUp() {
        service = new InventoryServiceImpl();
        inventoryMapper = mock(InventoryMapper.class);
        stockMapper = mock(SkuStockMapper.class);
        spuMapper = mock(SpuExtensionMapper.class);
        ledgerMapper = mock(StockLedgerMapper.class);
        ReflectionTestUtils.setField(service, "inventoryMapper", inventoryMapper);
        ReflectionTestUtils.setField(service, "skuStockMapper", stockMapper);
        ReflectionTestUtils.setField(service, "spuExtensionMapper", spuMapper);
        ReflectionTestUtils.setField(service, "stockLedgerMapper", ledgerMapper);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());

        UserInfoInTokenBO merchant = new UserInfoInTokenBO();
        merchant.setUserId(41L);
        merchant.setTenantId(301L);
        merchant.setSysType(SysTypeEnum.MULTISHOP.value());
        AuthUserContext.set(merchant);
    }

    @AfterEach
    void clearIdentity() {
        AuthUserContext.clean();
    }

    @Test
    void inventoryPageAlwaysUsesTenantFromAuthenticatedIdentity() {
        when(inventoryMapper.listInventory(301L, null, null, null, 20, 0L))
                .thenReturn(Collections.emptyList());
        when(inventoryMapper.countInventory(301L, null, null, null)).thenReturn(0L);

        InventoryPageVO<?> page = service.page(1, 20, null, null, null);

        assertEquals(0L, page.getTotal());
        verify(inventoryMapper).listInventory(301L, null, null, null, 20, 0L);
        verify(inventoryMapper).countInventory(301L, null, null, null);
        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper);
    }

    @Test
    void adjustmentCannotReachSkuOwnedByAnotherTenant() throws Exception {
        String key = "synthetic-adjustment-key-01";
        InventoryAdjustmentDTO request = new InventoryAdjustmentDTO();
        request.setSkuId("7001");
        request.setDelta(2);
        request.setKind("REPLENISH");
        request.setReason("synthetic acceptance stock");
        request.setVersion(1);
        String requestHash = sha256("7001|2|REPLENISH|synthetic acceptance stock|1");
        InventoryAdjustmentClaim claim = new InventoryAdjustmentClaim();
        claim.setRequestHash(requestHash);
        claim.setStatus("PROCESSING");
        when(inventoryMapper.getAdjustmentClaimForUpdate(301L, 41L, key)).thenReturn(claim);
        when(inventoryMapper.getSkuOwner(7001L, 301L)).thenReturn(null);

        InventoryOperationException failure = assertThrows(InventoryOperationException.class,
                () -> service.adjust(key, request));

        assertEquals("NOT_FOUND", failure.getCode());
        verify(inventoryMapper).insertAdjustmentClaim(301L, 41L, key, requestHash);
        verify(inventoryMapper).getSkuOwner(7001L, 301L);
        verifyNoInteractions(stockMapper, spuMapper, ledgerMapper);
    }

    @Test
    void platformAndConsumerCannotUseMerchantInventoryService() {
        for (Integer sysType : List.of(SysTypeEnum.PLATFORM.value(), SysTypeEnum.ORDINARY.value())) {
            AuthUserContext.get().setSysType(sysType);
            InventoryOperationException failure = assertThrows(InventoryOperationException.class,
                    () -> service.page(1, 20, null, null, null));
            assertEquals("FORBIDDEN", failure.getCode());
        }
        verifyNoInteractions(inventoryMapper, stockMapper, spuMapper, ledgerMapper);
    }

    @Test
    void replenishmentIsIdempotentAndPreservesReservationsAndLedgerVersion() throws Exception {
        String key = "synthetic-replenishment-key-01";
        InventoryAdjustmentDTO request = adjustment(3, "REPLENISH", 1);
        String requestHash = sha256("7001|3|REPLENISH|synthetic acceptance stock|1");
        AtomicReference<InventoryAdjustmentClaim> claim = new AtomicReference<>(claim(requestHash));
        when(inventoryMapper.getAdjustmentClaimForUpdate(301L, 41L, key)).thenAnswer(ignored -> claim.get());
        SkuOwner owner = new SkuOwner();
        owner.setSkuId(7001L); owner.setSpuId(8001L); owner.setShopId(301L); owner.setName("合成商品");
        when(inventoryMapper.getSkuOwner(7001L, 301L)).thenReturn(owner);
        SkuStock stock = new SkuStock();
        stock.setSkuId(7001L); stock.setActualStock(5); stock.setLockStock(2); stock.setStock(3); stock.setVersion(1);
        when(stockMapper.getBySkuIdForUpdate(7001L)).thenReturn(stock);
        SpuExtension extension = new SpuExtension();
        extension.setSpuId(8001L); extension.setActualStock(10); extension.setLockStock(2); extension.setStock(8);
        when(spuMapper.getBySpuIdForUpdate(8001L)).thenReturn(extension);
        when(stockMapper.adjustInventory(7001L, 3, 1)).thenReturn(1);
        when(spuMapper.adjustInventory(8001L, 3)).thenReturn(1);
        when(ledgerMapper.insertEvent(eq(7001L), anyString(), eq("REPLENISH"), eq(3), eq(0), eq(8), eq(2),
                eq("synthetic acceptance stock"))).thenReturn(1);
        when(inventoryMapper.completeAdjustmentClaim(eq(301L), eq(41L), eq(key), eq(requestHash), anyString()))
                .thenAnswer(invocation -> {
                    InventoryAdjustmentClaim completed = claim.get();
                    completed.setResultJson(invocation.getArgument(4));
                    completed.setStatus("COMPLETED");
                    return 1;
                });

        InventoryItemVO first = service.adjust(key, request);
        InventoryItemVO retry = service.adjust(key, request);

        assertEquals(8, first.getActualStock());
        assertEquals(2, first.getReservedStock());
        assertEquals(6, first.getAvailableStock());
        assertEquals(2, first.getVersion());
        assertEquals(first.getAvailableStock(), retry.getAvailableStock());
        verify(stockMapper, times(1)).adjustInventory(7001L, 3, 1);
        verify(spuMapper, times(1)).adjustInventory(8001L, 3);
        verify(ledgerMapper, times(1)).insertEvent(eq(7001L), anyString(), eq("REPLENISH"), eq(3), eq(0), eq(8), eq(2),
                eq("synthetic acceptance stock"));
    }

    @Test
    void stockLossCannotReduceOnHandBelowReservedQuantity() throws Exception {
        String key = "synthetic-count-loss-key-01";
        InventoryAdjustmentDTO request = adjustment(-4, "COUNT_LOSS", 1);
        String requestHash = sha256("7001|-4|COUNT_LOSS|synthetic acceptance stock|1");
        InventoryAdjustmentClaim claim = claim(requestHash);
        when(inventoryMapper.getAdjustmentClaimForUpdate(301L, 41L, key)).thenReturn(claim);
        SkuOwner owner = new SkuOwner();
        owner.setSkuId(7001L); owner.setSpuId(8001L); owner.setShopId(301L);
        when(inventoryMapper.getSkuOwner(7001L, 301L)).thenReturn(owner);
        SkuStock stock = new SkuStock();
        stock.setActualStock(5); stock.setLockStock(2); stock.setStock(3); stock.setVersion(1);
        when(stockMapper.getBySkuIdForUpdate(7001L)).thenReturn(stock);

        InventoryOperationException error = assertThrows(InventoryOperationException.class,
                () -> service.adjust(key, request));

        assertEquals("STOCK_BELOW_RESERVED", error.getCode());
        verify(stockMapper, never()).adjustInventory(any(), any(), any());
        verify(spuMapper, never()).adjustInventory(any(), any());
        verifyNoInteractions(ledgerMapper);
    }

    private InventoryAdjustmentDTO adjustment(int delta, String kind, int version) {
        InventoryAdjustmentDTO request = new InventoryAdjustmentDTO();
        request.setSkuId("7001"); request.setDelta(delta); request.setKind(kind);
        request.setReason("synthetic acceptance stock"); request.setVersion(version); return request;
    }

    private InventoryAdjustmentClaim claim(String requestHash) {
        InventoryAdjustmentClaim claim = new InventoryAdjustmentClaim();
        claim.setRequestHash(requestHash); claim.setStatus("PROCESSING"); return claim;
    }

    private String sha256(String value) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) hex.append(String.format("%02x", b));
        return hex.toString();
    }
}
