package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.mapper.InventoryMapper;
import com.mall4j.cloud.product.vo.InventoryItemVO;
import com.mall4j.cloud.product.vo.InventoryPageVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Synthetic SKU-page fixture: no seeded or demonstration inventory is read or changed. */
class InventoryPaginationRegressionTest {
    private static final Long SHOP = 301L;
    private InventoryServiceImpl service;
    private InventoryMapper mapper;
    private List<InventoryItemVO> fixtures;

    @BeforeEach
    void setUp() {
        service = new InventoryServiceImpl();
        mapper = mock(InventoryMapper.class);
        ReflectionTestUtils.setField(service, "inventoryMapper", mapper);
        ReflectionTestUtils.setField(service, "skuStockMapper", mock(com.mall4j.cloud.product.mapper.SkuStockMapper.class));
        ReflectionTestUtils.setField(service, "spuExtensionMapper", mock(com.mall4j.cloud.product.mapper.SpuExtensionMapper.class));
        ReflectionTestUtils.setField(service, "stockLedgerMapper", mock(com.mall4j.cloud.product.mapper.StockLedgerMapper.class));
        ReflectionTestUtils.setField(service, "objectMapper", new com.fasterxml.jackson.databind.ObjectMapper());

        UserInfoInTokenBO merchant = new UserInfoInTokenBO();
        merchant.setUserId(41L); merchant.setTenantId(SHOP); merchant.setSysType(SysTypeEnum.MULTISHOP.value());
        AuthUserContext.set(merchant);

        fixtures = new ArrayList<>();
        // Two real synthetic SPUs, 27 SKUs, in the mapper's stable spu_id/sku_id descending order.
        for (int i = 26; i >= 0; i--) {
            InventoryItemVO row = new InventoryItemVO();
            row.setSkuId(String.valueOf(10000L + i));
            row.setSpuId(i % 2 == 0 ? "9002" : "9001");
            row.setName(i % 2 == 0 ? "合成商品甲" : "合成商品乙");
            row.setSkuName("SKU-" + i); row.setActualStock(20 + i);
            row.setReservedStock(i % 3); row.setAvailableStock(i % 12); row.setVersion(1);
            fixtures.add(row);
        }
        when(mapper.listInventory(anyLong(), any(), any(), any(), anyInt(), anyLong())).thenAnswer(invocation -> {
            Long shopId = invocation.getArgument(0);
            String keyword = invocation.getArgument(1);
            Long spuId = invocation.getArgument(2);
            Boolean lowStock = invocation.getArgument(3);
            int limit = invocation.getArgument(4);
            long offset = invocation.getArgument(5);
            List<InventoryItemVO> filtered = selected(shopId, keyword, spuId, lowStock);
            if (offset >= filtered.size()) return List.of();
            return filtered.subList((int) offset, Math.min(filtered.size(), (int) offset + limit));
        });
        when(mapper.countInventory(anyLong(), any(), any(), any())).thenAnswer(invocation ->
                (long) selected(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2), invocation.getArgument(3)).size());
    }

    @AfterEach
    void clearAuth() { AuthUserContext.clean(); }

    @Test
    void moreThanOnePageHasNoDuplicatesOrMissingSkusAtBothFrozenPageSizes() {
        for (int pageSize : List.of(10, 20)) {
            List<String> collected = new ArrayList<>();
            InventoryPageVO<InventoryItemVO> first = service.page(1, pageSize, null, null, null);
            assertEquals(27L, first.getTotal());
            assertEquals((27 + pageSize - 1) / pageSize, first.getPages());
            for (int page = 1; page <= first.getPages(); page++) {
                InventoryPageVO<InventoryItemVO> result = service.page(page, pageSize, null, null, null);
                result.getList().forEach(row -> collected.add(row.getSkuId()));
            }
            assertEquals(27, collected.size());
            assertEquals(27, Set.copyOf(collected).size());
            assertEquals(fixtures.stream().map(InventoryItemVO::getSkuId).collect(Collectors.toSet()), Set.copyOf(collected));
        }
        verify(mapper, atLeast(4)).countInventory(SHOP, null, null, null);
    }

    @Test
    void spuAndLowStockFiltersUseTheSameSyntheticRowsForCountAndPageAndNeverAcceptClientShop() {
        List<InventoryItemVO> expected = selected(SHOP, null, 9001L, true);
        InventoryPageVO<InventoryItemVO> filtered = service.page(1, 10, null, "9001", true);
        assertEquals((long) expected.size(), filtered.getTotal());
        assertEquals(expected.subList(0, Math.min(10, expected.size())).stream().map(InventoryItemVO::getSkuId).toList(),
                filtered.getList().stream().map(InventoryItemVO::getSkuId).toList());
        verify(mapper).countInventory(SHOP, null, 9001L, true);
        verify(mapper).listInventory(SHOP, null, 9001L, true, 10, 0L);

        AuthUserContext.get().setTenantId(302L);
        InventoryPageVO<InventoryItemVO> foreignShop = service.page(1, 10, null, null, null);
        assertEquals(0L, foreignShop.getTotal());
        assertTrue(foreignShop.getList().isEmpty());
        verify(mapper).countInventory(302L, null, null, null);
        verify(mapper).listInventory(302L, null, null, null, 10, 0L);
    }

    @Test
    void inventorySqlSharesItsFilterAndKeepsDeterministicSkuOrdering() throws Exception {
        String xml;
        try (var stream = getClass().getClassLoader().getResourceAsStream("mapper/InventoryMapper.xml")) {
            assertNotNull(stream);
            xml = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        assertEquals(2, occurrences(xml, "<include refid=\"inventoryFilter\"/>"));
        assertTrue(xml.contains("order by p.spu_id desc, s.sku_id desc limit #{limit} offset #{offset}"));
        assertTrue(xml.contains("where p.shop_id=#{shopId}"));
        assertTrue(xml.contains("s.status != -1 and p.status != -1"));
    }

    private List<InventoryItemVO> selected(Long shopId, String keyword, Long spuId, Boolean lowStockOnly) {
        if (!SHOP.equals(shopId)) return List.of();
        return fixtures.stream().filter(row -> spuId == null || String.valueOf(spuId).equals(row.getSpuId()))
                .filter(row -> keyword == null || row.getName().contains(keyword) || row.getSkuName().contains(keyword))
                .filter(row -> !Boolean.TRUE.equals(lowStockOnly) || row.getAvailableStock() <= 10)
                .sorted(Comparator.comparing(InventoryItemVO::getSpuId).reversed()
                        .thenComparing(InventoryItemVO::getSkuId, Comparator.reverseOrder())).toList();
    }

    private int occurrences(String text, String token) {
        int count = 0, index = 0;
        while ((index = text.indexOf(token, index)) >= 0) { count++; index += token.length(); }
        return count;
    }
}
