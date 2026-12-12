package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.SkuDTO;
import com.mall4j.cloud.product.mapper.InventoryMapper;
import com.mall4j.cloud.product.mapper.SkuMapper;
import com.mall4j.cloud.product.mapper.SkuStockLockMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.model.Sku;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.service.SkuStockService;
import com.mall4j.cloud.product.service.SpuSkuAttrValueService;
import com.mall4j.cloud.product.vo.InventoryItemVO;
import com.mall4j.cloud.product.vo.InventoryPageVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** In-memory synthetic lifecycle fixture for SKU writes plus the actual inventory paging service. */
class SkuInventoryLifecycleRegressionTest {
    private static final long SPU_A = 101L;
    private static final long SPU_B = 102L;
    private static final long SHOP = 301L;
    private final List<SkuVO> activeSkus = new ArrayList<>();
    private final Map<Long, SkuStock> stocks = new HashMap<>();
    private final Map<Long, Integer> spuActualTotals = new HashMap<>();
    private SkuMapper skuMapper;
    private SkuStockService stockService;
    private SkuStockMapper skuStockMapper;
    private SkuStockLockMapper lockMapper;
    private SpuExtensionMapper extensionMapper;
    private SkuServiceImpl skuService;
    private InventoryServiceImpl inventoryService;
    private InventoryMapper inventoryMapper;

    @BeforeEach
    void setUp() {
        for (int i = 0; i < 24; i++) addInitial(5001L + i, SPU_A, 5 + i, i % 3);
        for (int i = 0; i < 3; i++) addInitial(7001L + i, SPU_B, 10 + i, 0);
        spuActualTotals.put(SPU_A, activeSkus.stream().filter(row -> row.getSpuId().equals(SPU_A))
                .mapToInt(row -> stocks.get(row.getSkuId()).getActualStock()).sum());
        spuActualTotals.put(SPU_B, activeSkus.stream().filter(row -> row.getSpuId().equals(SPU_B))
                .mapToInt(row -> stocks.get(row.getSkuId()).getActualStock()).sum());

        skuMapper = mock(SkuMapper.class); stockService = mock(SkuStockService.class);
        skuStockMapper = mock(SkuStockMapper.class); lockMapper = mock(SkuStockLockMapper.class);
        extensionMapper = mock(SpuExtensionMapper.class);
        SpuSkuAttrValueService attrService = mock(SpuSkuAttrValueService.class);
        skuService = new SkuServiceImpl();
        ReflectionTestUtils.setField(skuService, "skuMapper", skuMapper);
        ReflectionTestUtils.setField(skuService, "skuStockService", stockService);
        ReflectionTestUtils.setField(skuService, "spuSkuAttrValueService", attrService);
        ReflectionTestUtils.setField(skuService, "skuStockLockMapper", lockMapper);
        ReflectionTestUtils.setField(skuService, "skuStockMapper", skuStockMapper);
        ReflectionTestUtils.setField(skuService, "spuExtensionMapper", extensionMapper);
        ReflectionTestUtils.setField(skuService, "memberPrices", new com.mall4j.cloud.product.service.MemberSkuPriceService(
                mock(org.springframework.jdbc.core.JdbcTemplate.class), mock(com.mall4j.cloud.api.user.feign.MemberFeignClient.class),
                new com.fasterxml.jackson.databind.ObjectMapper()));

        when(skuMapper.listBySpuId(anyLong())).thenAnswer(invocation -> activeSkus.stream()
                .filter(row -> row.getSpuId().equals(invocation.<Long>getArgument(0))).toList());
        doAnswer(invocation -> {
            List<SkuDTO> requested = invocation.getArgument(0);
            for (int i = 0; i < requested.size(); i++) {
                SkuDTO dto = requested.get(i);
                long newId = 9001L + i;
                dto.setSkuId(newId);
                SkuVO sku = new SkuVO(); sku.setSkuId(newId); sku.setSpuId(dto.getSpuId());
                sku.setSkuName(dto.getSkuName()); sku.setPriceFee(dto.getPriceFee()); sku.setStatus(1);
                activeSkus.add(sku);
            }
            return null;
        }).when(skuMapper).saveBatch(anyList());
        when(skuMapper.update(any(Sku.class))).thenAnswer(invocation -> {
            Sku update = invocation.getArgument(0);
            SkuVO current = activeSkus.stream().filter(row -> row.getSkuId().equals(update.getSkuId())).findFirst().orElse(null);
            if (current == null) return 0;
            if (Integer.valueOf(-1).equals(update.getStatus())) activeSkus.remove(current);
            else if (update.getPriceFee() != null) current.setPriceFee(update.getPriceFee());
            else if (update.getSkuName() != null) current.setSkuName(update.getSkuName());
            return 1;
        });
        doAnswer(invocation -> {
            List<SkuStock> additions = invocation.getArgument(0);
            additions.forEach(stock -> stocks.put(stock.getSkuId(), stock));
            return null;
        }).when(stockService).saveBatch(anyList());
        when(skuStockMapper.getBySkuIdForUpdate(anyLong())).thenAnswer(invocation -> stocks.get(invocation.getArgument(0)));
        when(lockMapper.countActiveBySkuIds(anyList())).thenReturn(0);
        when(extensionMapper.adjustInventory(anyLong(), anyInt())).thenAnswer(invocation -> {
            Long spuId = invocation.getArgument(0); Integer delta = invocation.getArgument(1);
            spuActualTotals.compute(spuId, (ignored, total) -> total + delta);
            return 1;
        });

        inventoryMapper = mock(InventoryMapper.class);
        inventoryService = new InventoryServiceImpl();
        ReflectionTestUtils.setField(inventoryService, "inventoryMapper", inventoryMapper);
        ReflectionTestUtils.setField(inventoryService, "skuStockMapper", skuStockMapper);
        ReflectionTestUtils.setField(inventoryService, "spuExtensionMapper", extensionMapper);
        ReflectionTestUtils.setField(inventoryService, "stockLedgerMapper", mock(com.mall4j.cloud.product.mapper.StockLedgerMapper.class));
        ReflectionTestUtils.setField(inventoryService, "objectMapper", new com.fasterxml.jackson.databind.ObjectMapper());
        when(inventoryMapper.listInventory(anyLong(), any(), any(), any(), anyInt(), anyLong())).thenAnswer(invocation -> {
            List<InventoryItemVO> rows = inventoryRows(invocation.getArgument(0), invocation.getArgument(1),
                    invocation.getArgument(2), invocation.getArgument(3));
            long offset = invocation.getArgument(5); int limit = invocation.getArgument(4);
            if (offset >= rows.size()) return List.of();
            return rows.subList((int) offset, Math.min(rows.size(), (int) offset + limit));
        });
        when(inventoryMapper.countInventory(anyLong(), any(), any(), any())).thenAnswer(invocation ->
                (long) inventoryRows(invocation.getArgument(0), invocation.getArgument(1),
                        invocation.getArgument(2), invocation.getArgument(3)).size());

        UserInfoInTokenBO merchant = new UserInfoInTokenBO();
        merchant.setUserId(41L); merchant.setTenantId(SHOP); merchant.setSysType(SysTypeEnum.MULTISHOP.value());
        AuthUserContext.set(merchant);
    }

    @AfterEach
    void clearAuth() { AuthUserContext.clean(); }

    @Test
    void addEditAndDeleteKeepSkuIdsStockPagesAndSpuActualTotalsConsistent() {
        List<Long> originalIds = activeSkus.stream().map(SkuVO::getSkuId).toList();
        int originalTotal = spuActualTotals.get(SPU_A);
        SkuStock retainedBefore = copy(stocks.get(5001L));

        List<SkuDTO> addRequest = activeFor(SPU_A).stream().map(this::editDto).collect(Collectors.toCollection(ArrayList::new));
        SkuDTO added = new SkuDTO(); added.setSkuId(null); added.setSkuName("新增合成规格");
        added.setPriceFee(200L); added.setStock(6); added.setSpuSkuAttrValues(List.of()); addRequest.add(added);
        skuService.update(SPU_A, addRequest);

        assertEquals(28, collectAll(10).size());
        assertEquals(28, collectAll(20).size());
        assertTrue(activeSkus.stream().map(SkuVO::getSkuId).collect(Collectors.toSet()).containsAll(originalIds));
        assertEquals(6, stocks.get(9001L).getActualStock());
        assertEquals(originalTotal + 6, spuActualTotals.get(SPU_A));

        List<SkuDTO> editRequest = activeFor(SPU_A).stream().map(this::editDto).toList();
        editRequest.stream().filter(row -> row.getSkuId().equals(5001L)).findFirst().orElseThrow().setPriceFee(999L);
        skuService.update(SPU_A, editRequest);
        assertEquals(5001L, activeSkus.stream().filter(row -> row.getSkuId().equals(5001L)).findFirst().orElseThrow().getSkuId());
        assertEquals(999L, activeSkus.stream().filter(row -> row.getSkuId().equals(5001L)).findFirst().orElseThrow().getPriceFee());
        assertEquals(retainedBefore.getActualStock(), stocks.get(5001L).getActualStock());
        assertEquals(retainedBefore.getLockStock(), stocks.get(5001L).getLockStock());
        assertEquals(retainedBefore.getStock(), stocks.get(5001L).getStock());
        assertEquals(28, collectAll(10).size());

        long removedId = 5004L; // this synthetic SKU has no reservation or order-reference row
        List<SkuDTO> deleteRequest = activeFor(SPU_A).stream().filter(row -> !row.getSkuId().equals(removedId))
                .map(this::editDto).toList();
        int removedActual = stocks.get(removedId).getActualStock();
        skuService.update(SPU_A, deleteRequest);

        List<String> afterDelete = collectAll(10);
        assertEquals(27, afterDelete.size());
        assertFalse(afterDelete.contains(String.valueOf(removedId)));
        assertEquals(27, Set.copyOf(afterDelete).size());
        assertEquals(originalTotal + 6 - removedActual, spuActualTotals.get(SPU_A));
        verify(extensionMapper).adjustInventory(SPU_A, 6);
        verify(extensionMapper).adjustInventory(SPU_A, -removedActual);
    }

    private void addInitial(long skuId, long spuId, int actual, int reserved) {
        SkuVO sku = new SkuVO(); sku.setSkuId(skuId); sku.setSpuId(spuId); sku.setSkuName("SKU-" + skuId);
        sku.setPriceFee(100L); sku.setStatus(1); activeSkus.add(sku);
        SkuStock stock = new SkuStock(); stock.setSkuId(skuId); stock.setActualStock(actual);
        stock.setLockStock(reserved); stock.setStock(actual - reserved); stock.setVersion(1); stocks.put(skuId, stock);
    }

    private List<SkuVO> activeFor(long spuId) {
        return activeSkus.stream().filter(row -> row.getSpuId().equals(spuId)).toList();
    }

    private SkuDTO editDto(SkuVO source) {
        SkuDTO dto = new SkuDTO(); dto.setSkuId(source.getSkuId()); dto.setSkuName(source.getSkuName());
        dto.setPriceFee(source.getPriceFee()); dto.setStock(0); dto.setSpuSkuAttrValues(List.of()); return dto;
    }

    private List<InventoryItemVO> inventoryRows(Long shopId, String keyword, Long spuId, Boolean lowStockOnly) {
        if (!Long.valueOf(SHOP).equals(shopId)) return List.of();
        return activeSkus.stream().filter(row -> spuId == null || spuId.equals(row.getSpuId()))
                .map(sku -> {
                    SkuStock stock = stocks.get(sku.getSkuId());
                    InventoryItemVO item = new InventoryItemVO(); item.setSkuId(String.valueOf(sku.getSkuId()));
                    item.setSpuId(String.valueOf(sku.getSpuId())); item.setName(sku.getSpuId().equals(SPU_A) ? "合成甲" : "合成乙");
                    item.setSkuName(sku.getSkuName()); item.setActualStock(stock.getActualStock());
                    item.setReservedStock(stock.getLockStock()); item.setAvailableStock(stock.getStock()); item.setVersion(stock.getVersion());
                    return item;
                })
                .filter(item -> keyword == null || item.getName().contains(keyword) || item.getSkuName().contains(keyword))
                .filter(item -> !Boolean.TRUE.equals(lowStockOnly) || item.getAvailableStock() <= 10)
                .sorted(Comparator.comparing(InventoryItemVO::getSpuId, Comparator.reverseOrder())
                        .thenComparing(InventoryItemVO::getSkuId, Comparator.reverseOrder())).toList();
    }

    private List<String> collectAll(int pageSize) {
        InventoryPageVO<InventoryItemVO> first = inventoryService.page(1, pageSize, null, null, null);
        List<String> ids = new ArrayList<>();
        for (int pageNum = 1; pageNum <= first.getPages(); pageNum++) {
            inventoryService.page(pageNum, pageSize, null, null, null).getList()
                    .forEach(item -> ids.add(item.getSkuId()));
        }
        assertEquals(first.getTotal().intValue(), ids.size());
        return ids;
    }

    private SkuStock copy(SkuStock source) {
        SkuStock copy = new SkuStock(); copy.setSkuId(source.getSkuId()); copy.setActualStock(source.getActualStock());
        copy.setLockStock(source.getLockStock()); copy.setStock(source.getStock()); copy.setVersion(source.getVersion()); return copy;
    }
}
