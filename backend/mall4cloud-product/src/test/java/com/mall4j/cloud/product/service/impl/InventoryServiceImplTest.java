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
import com.mall4j.cloud.product.vo.InventoryPageVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;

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

    private String sha256(String value) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) hex.append(String.format("%02x", b));
        return hex.toString();
    }
}
