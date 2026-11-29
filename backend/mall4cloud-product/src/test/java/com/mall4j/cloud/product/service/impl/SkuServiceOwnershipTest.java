package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.product.dto.SkuDTO;
import com.mall4j.cloud.product.dto.SpuDTO;
import com.mall4j.cloud.product.mapper.SkuMapper;
import com.mall4j.cloud.product.model.Sku;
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

    @BeforeEach
    void setUp() {
        service = new SkuServiceImpl();
        mapper = mock(SkuMapper.class);
        stockService = mock(SkuStockService.class);
        attributeService = mock(SpuSkuAttrValueService.class);
        ReflectionTestUtils.setField(service, "skuMapper", mapper);
        ReflectionTestUtils.setField(service, "skuStockService", stockService);
        ReflectionTestUtils.setField(service, "spuSkuAttrValueService", attributeService);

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
        verify(attributeService, never()).changeStatusBySkuId(anyList(), any());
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

    private SkuDTO sku(Long skuId) {
        SkuDTO item = new SkuDTO();
        item.setSkuId(skuId);
        item.setPriceFee(125L);
        item.setStock(0);
        item.setSpuSkuAttrValues(List.of());
        return item;
    }
}
