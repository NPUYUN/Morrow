package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.product.dto.SkuDTO;
import com.mall4j.cloud.product.dto.SpuDTO;
import com.mall4j.cloud.product.dto.SpuSkuAttrValueDTO;
import com.mall4j.cloud.product.mapper.SkuMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SkuStockLockMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.model.Sku;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.service.SkuStockService;
import com.mall4j.cloud.product.service.SpuSkuAttrValueService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class SkuServiceOwnershipTest {
    private static final Long SPU_ID = 101L;
    private static final Long OWN_SKU_ID = 1001L;
    private static final Long FOREIGN_SKU_ID = 2001L;

    private SkuServiceImpl service;
    private SkuMapper mapper;
    private SkuStockService stockService;
    private SpuSkuAttrValueService attributeService;
    private SkuStockLockMapper stockLockMapper;
    private SkuStockMapper stockMapper;
    private SpuExtensionMapper extensionMapper;

    @BeforeEach
    void setUp() {
        service = new SkuServiceImpl();
        mapper = mock(SkuMapper.class);
        stockService = mock(SkuStockService.class);
        attributeService = mock(SpuSkuAttrValueService.class);
        stockLockMapper = mock(SkuStockLockMapper.class);
        stockMapper = mock(SkuStockMapper.class);
        extensionMapper = mock(SpuExtensionMapper.class);
        ReflectionTestUtils.setField(service, "skuMapper", mapper);
        ReflectionTestUtils.setField(service, "skuStockService", stockService);
        ReflectionTestUtils.setField(service, "spuSkuAttrValueService", attributeService);
        ReflectionTestUtils.setField(service, "skuStockLockMapper", stockLockMapper);
        ReflectionTestUtils.setField(service, "skuStockMapper", stockMapper);
        ReflectionTestUtils.setField(service, "spuExtensionMapper", extensionMapper);
        ReflectionTestUtils.setField(service, "memberPrices", new com.mall4j.cloud.product.service.MemberSkuPriceService(
                mock(org.springframework.jdbc.core.JdbcTemplate.class), mock(com.mall4j.cloud.api.user.feign.MemberFeignClient.class),
                new com.fasterxml.jackson.databind.ObjectMapper()));

        SkuVO owned = new SkuVO();
        owned.setSkuId(OWN_SKU_ID);
        owned.setSpuId(SPU_ID);
        when(mapper.listBySpuId(SPU_ID)).thenReturn(List.of(owned));
    }

    @Test
    void mixedQuickPriceUpdatesRejectForeignSkuBeforeWritingAnyPrice() {
        SpuDTO request = quickUpdate(List.of(sku(OWN_SKU_ID), sku(FOREIGN_SKU_ID)));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.updateAmountOrStock(request));

        assertEquals("NOT_FOUND", error.getCode());
        verify(mapper, never()).update(any());
        verify(mapper, never()).saveBatch(anyList());
        verifyNoInteractions(stockService, attributeService);
    }

    @Test
    void fullUpdateRejectsForeignSkuBeforeInsertingNewOrDeletingExistingSkus() {
        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.update(SPU_ID, List.of(sku(null), sku(FOREIGN_SKU_ID))));

        assertEquals("NOT_FOUND", error.getCode());
        verify(mapper, never()).update(any());
        verify(mapper, never()).saveBatch(anyList());
        verifyNoInteractions(stockService, attributeService);
    }

    @Test
    void quickUpdateCarriesTheAuthorizedSpuIntoTheConditionalWrite() {
        when(mapper.update(any(Sku.class))).thenReturn(1);
        SkuDTO item = sku(OWN_SKU_ID);
        item.setSpuId(999L);

        service.updateAmountOrStock(quickUpdate(List.of(item)));

        ArgumentCaptor<Sku> updated = ArgumentCaptor.forClass(Sku.class);
        verify(mapper).update(updated.capture());
        assertEquals(SPU_ID, updated.getValue().getSpuId());
        assertEquals(OWN_SKU_ID, updated.getValue().getSkuId());
        assertEquals(125L, updated.getValue().getPriceFee());
    }

    @Test
    void quickUpdateCannotInsertAnUnidentifiedSku() {
        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.updateAmountOrStock(quickUpdate(List.of(sku(null)))));

        assertEquals("NOT_FOUND", error.getCode());
        verify(mapper, never()).update(any());
        verify(mapper, never()).saveBatch(anyList());
    }

    @Test
    void quickUpdateRejectsInventoryMutationOutsideTheInventoryService() {
        SkuDTO sku = sku(OWN_SKU_ID);
        sku.setChangeStock(3);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.updateAmountOrStock(quickUpdate(List.of(sku))));

        assertEquals("VALIDATION_FAILED", error.getCode());
        verify(mapper, never()).update(any());
    }

    @Test
    void fullUpdateRejectsDuplicateExistingIdsBeforeAnyWrite() {
        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.update(SPU_ID, List.of(sku(OWN_SKU_ID), sku(OWN_SKU_ID))));

        assertEquals("VALIDATION_FAILED", error.getCode());
        verify(mapper, never()).update(any());
        verify(mapper, never()).saveBatch(anyList());
        verifyNoInteractions(stockService, attributeService);
    }

    @Test
    void fullUpdateStillSupportsExistingAndNewSkusWithSeparateStockInitialization() {
        when(mapper.update(any(Sku.class))).thenReturn(1);
        doAnswer(invocation -> {
            List<SkuDTO> inserted = invocation.getArgument(0);
            inserted.get(0).setSkuId(1002L);
            return null;
        }).when(mapper).saveBatch(anyList());

        service.update(SPU_ID, List.of(sku(OWN_SKU_ID), sku(null)));

        verify(mapper).update(argThat(updated -> OWN_SKU_ID.equals(updated.getSkuId())
                && SPU_ID.equals(updated.getSpuId())));
        verify(stockService).saveBatch(argThat(stocks -> stocks.size() == 1
                && Long.valueOf(1002L).equals(stocks.get(0).getSkuId())
                && Integer.valueOf(0).equals(stocks.get(0).getActualStock())));
        verify(attributeService).changeStatusBySkuId(List.of(OWN_SKU_ID), -1);
    }

    @Test
    void editingExistingSkuReplacesItsPropertiesWithoutTouchingInventory() {
        when(mapper.update(any(Sku.class))).thenReturn(1);
        SkuDTO updated = sku(OWN_SKU_ID);
        SpuSkuAttrValueDTO color = new SpuSkuAttrValueDTO();
        color.setAttrId(31L); color.setAttrName("颜色");
        color.setAttrValueId(0L); color.setAttrValueName("蓝色");
        updated.setSpuSkuAttrValues(List.of(color));

        service.update(SPU_ID, List.of(updated));

        verify(attributeService).changeStatusBySkuId(List.of(OWN_SKU_ID), -1);
        verify(attributeService).saveBatch(argThat(attributes -> attributes.size() == 1
                && SPU_ID.equals(attributes.get(0).getSpuId())
                && OWN_SKU_ID.equals(attributes.get(0).getSkuId())
                && "蓝色".equals(attributes.get(0).getAttrValueName())
                && Integer.valueOf(1).equals(attributes.get(0).getStatus())));
        verifyNoInteractions(stockMapper, extensionMapper, stockService);
    }

    @Test
    void fullUpdateWritesExistingSkuNameAndMerchantCodeWithoutChangingItsStock() {
        when(mapper.update(any(Sku.class))).thenReturn(1);
        SkuDTO updated = sku(OWN_SKU_ID);
        updated.setSkuName("更新后的规格名");
        updated.setPartyCode("SHOP-UPDATED-01");

        service.update(SPU_ID, List.of(updated));

        ArgumentCaptor<Sku> captor = ArgumentCaptor.forClass(Sku.class);
        verify(mapper).update(captor.capture());
        assertEquals("更新后的规格名", captor.getValue().getSkuName());
        assertEquals("SHOP-UPDATED-01", captor.getValue().getPartyCode());
        verifyNoInteractions(stockMapper, extensionMapper, stockService);
    }

    @Test
    void addingNewSkuAdjustsAggregateStockByItsInitialInventory() {
        when(extensionMapper.adjustInventory(SPU_ID, 5)).thenReturn(1);
        when(mapper.update(any(Sku.class))).thenReturn(1);
        doAnswer(invocation -> {
            List<SkuDTO> inserted = invocation.getArgument(0);
            inserted.get(0).setSkuId(1002L);
            return null;
        }).when(mapper).saveBatch(anyList());
        SkuDTO added = sku(null);
        added.setStock(5);

        service.update(SPU_ID, List.of(sku(OWN_SKU_ID), added));

        verify(stockService).saveBatch(argThat(stocks -> stocks.size() == 1
                && Integer.valueOf(5).equals(stocks.get(0).getActualStock())));
        verify(extensionMapper).adjustInventory(SPU_ID, 5);
    }

    @Test
    void removingUnreservedSkuAdjustsAggregateStockAndPreservesSeparateLedgerPath() {
        when(extensionMapper.adjustInventory(SPU_ID, -8)).thenReturn(1);
        doAnswer(invocation -> {
            List<SkuDTO> inserted = invocation.getArgument(0);
            inserted.get(0).setSkuId(1002L);
            return null;
        }).when(mapper).saveBatch(anyList());
        when(mapper.update(any(Sku.class))).thenReturn(1);
        SkuStock stock = new SkuStock();
        stock.setSkuId(OWN_SKU_ID); stock.setActualStock(8); stock.setStock(6); stock.setLockStock(0);
        when(stockMapper.getBySkuIdForUpdate(OWN_SKU_ID)).thenReturn(stock);
        when(mapper.listBySpuId(SPU_ID)).thenReturn(List.of(ownedSku()));

        service.update(SPU_ID, List.of(sku(null)));

        verify(extensionMapper).adjustInventory(SPU_ID, -8);
        verify(stockMapper).getBySkuIdForUpdate(OWN_SKU_ID);
        verify(mapper).update(argThat(deleted -> OWN_SKU_ID.equals(deleted.getSkuId())
                && Integer.valueOf(-1).equals(deleted.getStatus())));
    }

    @Test
    void fullUpdateCannotRemoveSkuReferencedByPendingOrConsumedOrders() {
        SkuStock stock = new SkuStock();
        stock.setSkuId(OWN_SKU_ID); stock.setActualStock(4); stock.setStock(4); stock.setLockStock(0);
        when(stockMapper.getBySkuIdForUpdate(OWN_SKU_ID)).thenReturn(stock);
        when(stockLockMapper.countActiveBySkuIds(List.of(OWN_SKU_ID))).thenReturn(1);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.update(SPU_ID, List.of(sku(null))));

        assertEquals("RESOURCE_IN_USE", error.getCode());
        verify(stockLockMapper).countActiveBySkuIds(List.of(OWN_SKU_ID));
        verify(mapper, never()).update(any());
        verify(mapper, never()).saveBatch(anyList());
        verify(extensionMapper, never()).adjustInventory(any(), any());
        verify(stockService, never()).saveBatch(anyList());
        verify(attributeService, never()).changeStatusBySkuId(anyList(), any());
    }

    @Test
    void deletingWholeSpuCannotSoftDeleteSkuWithAnActiveOrderReference() {
        SkuStock stock = new SkuStock();
        stock.setSkuId(OWN_SKU_ID); stock.setActualStock(4); stock.setStock(4); stock.setLockStock(0);
        when(stockMapper.getBySkuIdForUpdate(OWN_SKU_ID)).thenReturn(stock);
        when(stockLockMapper.countActiveBySkuIds(List.of(OWN_SKU_ID))).thenReturn(1);

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.deleteBySpuId(SPU_ID));

        assertEquals("RESOURCE_IN_USE", error.getCode());
        verify(mapper, never()).updateBySpuId(SPU_ID);
        verify(mapper, never()).deleteById(OWN_SKU_ID);
    }

    @Test
    void skuWithReservedStockCannotBeRemovedEvenWithoutAReferenceRow() {
        SkuStock stock = new SkuStock();
        stock.setSkuId(OWN_SKU_ID); stock.setActualStock(4); stock.setStock(2); stock.setLockStock(2);
        when(stockMapper.getBySkuIdForUpdate(OWN_SKU_ID)).thenReturn(stock);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.update(SPU_ID, List.of(sku(null))));

        assertEquals("RESOURCE_IN_USE", error.getCode());
        verify(stockLockMapper, never()).countActiveBySkuIds(anyList());
        verify(mapper, never()).saveBatch(anyList());
    }

    @Test
    void aMissingOwnedRowDuringQuickWriteIsAConflict() {
        when(mapper.update(any(Sku.class))).thenReturn(0);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.updateAmountOrStock(quickUpdate(List.of(sku(OWN_SKU_ID)))));

        assertEquals("VERSION_CONFLICT", error.getCode());
    }

    private SpuDTO quickUpdate(List<SkuDTO> items) {
        SpuDTO request = new SpuDTO();
        request.setSpuId(SPU_ID);
        request.setSkuList(items);
        return request;
    }

    private SkuVO ownedSku() {
        SkuVO owned = new SkuVO(); owned.setSkuId(OWN_SKU_ID); owned.setSpuId(SPU_ID); return owned;
    }

    private SkuDTO sku(Long skuId) {
        SkuDTO item = new SkuDTO();
        item.setSkuId(skuId);
        item.setPriceFee(125L);
        item.setStock(0);
        item.setSpuSkuAttrValues(List.of());
        return item;
    }
}
