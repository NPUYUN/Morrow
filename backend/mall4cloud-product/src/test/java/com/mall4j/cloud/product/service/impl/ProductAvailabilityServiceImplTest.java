package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopDetailVO;
import com.mall4j.cloud.api.product.constant.ProductSaleStatusEnum;
import com.mall4j.cloud.api.product.vo.CategoryVO;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.mapper.CategoryMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.model.SkuStock;
import com.mall4j.cloud.product.service.SkuService;
import com.mall4j.cloud.product.service.SpuService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductAvailabilityServiceImplTest {

    private static final long SPU_ID = 30L;
    private static final long SKU_ID = 31L;
    private ProductAvailabilityServiceImpl service;
    private SpuService spuService;
    private SkuService skuService;
    private SkuStockMapper stockMapper;
    private CategoryMapper categoryMapper;
    private ShopDetailFeignClient shopClient;

    @BeforeEach
    void setUp() throws Exception {
        service = new ProductAvailabilityServiceImpl();
        spuService = mock(SpuService.class);
        skuService = mock(SkuService.class);
        stockMapper = mock(SkuStockMapper.class);
        categoryMapper = mock(CategoryMapper.class);
        shopClient = mock(ShopDetailFeignClient.class);
        setField("spuService", spuService);
        setField("skuService", skuService);
        setField("skuStockMapper", stockMapper);
        setField("categoryMapper", categoryMapper);
        setField("shopDetailFeignClient", shopClient);
    }

    @Test
    void transactionSnapshotSaleabilityNeverReadsStaleProductCache() {
        SpuVO old = spu(0, 0L);
        old.setReviewStatus("DRAFT");
        when(spuService.getBySpuId(SPU_ID)).thenReturn(old);
        SpuVO current = spu(1, 0L);
        current.setReviewStatus("APPROVED");
        when(categoryMapper.getByIdAndShopId(10L, 0L)).thenReturn(enabledCategory());

        ProductAvailabilityVO result = service.getSpuSaleabilityForSnapshot(current);

        assertEquals("ON_SALE", result.getSaleStatus());
        assertTrue(result.getAvailable());
        assertNull(result.getUnavailableReason());
        verify(spuService, never()).getBySpuId(SPU_ID);
    }

    @Test
    void distinguishesReviewingOffShelfAndClosedShop() {
        SpuVO spu = spu(3, 0L);
        spu.setReviewStatus("PENDING");
        when(spuService.getBySpuId(SPU_ID)).thenReturn(spu);
        assertEquals(ProductSaleStatusEnum.REVIEWING.name(), service.getSpuSaleability(SPU_ID).getSaleStatus());

        spu.setReviewStatus("APPROVED");
        spu.setStatus(0);
        assertEquals(ProductSaleStatusEnum.OFF_SHELF.name(), service.getSpuSaleability(SPU_ID).getSaleStatus());

        spu.setStatus(1);
        spu.setShopId(77L);
        ShopDetailVO shop = new ShopDetailVO();
        shop.setShopId(77L);
        shop.setShopStatus(0);
        when(shopClient.getShopDetailByShopIdAndShopName(Collections.singletonList(77L), ""))
                .thenReturn(ServerResponseEntity.success(Collections.singletonList(shop)));
        ProductAvailabilityVO closed = service.getSpuSaleability(SPU_ID);
        assertEquals(ProductSaleStatusEnum.SHOP_CLOSED.name(), closed.getSaleStatus());
        assertNotNull(closed.getUnavailableReason());
    }

    @Test
    void usesCurrentSkuPriceAndSellableStockAndReportsShortage() {
        SpuVO spu = spu(1, 0L);
        when(spuService.getBySpuId(SPU_ID)).thenReturn(spu);
        when(categoryMapper.getByIdAndShopId(10L, 0L)).thenReturn(enabledCategory());
        SkuVO sku = new SkuVO();
        sku.setSpuId(SPU_ID);
        sku.setStatus(1);
        sku.setPriceFee(1299L);
        when(skuService.getSkuBySkuId(SKU_ID)).thenReturn(sku);
        SkuStock stock = new SkuStock();
        stock.setStock(4);
        stock.setActualStock(9);
        stock.setLockStock(5);
        when(stockMapper.getBySkuId(SKU_ID)).thenReturn(stock);

        ProductAvailabilityVO shortResult = service.checkAvailability(SPU_ID, SKU_ID, 5);
        assertFalse(shortResult.getAvailable());
        assertEquals(4, shortResult.getAvailableStock());
        assertEquals("库存不足，当前可售库存为4件", shortResult.getUnavailableReason());
        assertEquals(1299L, shortResult.getSkuPriceFee());

        sku.setPriceFee(1400L);
        ProductAvailabilityVO currentResult = service.checkAvailability(SPU_ID, SKU_ID, 3);
        assertTrue(currentResult.getAvailable());
        assertEquals(1400L, currentResult.getSkuPriceFee());
        assertEquals(4, currentResult.getAvailableStock());
        verify(stockMapper, never()).getBySkuIdForUpdate(SKU_ID);
    }

    @Test
    void rejectsMissingSkuAsUnavailableAndExplainsIt() {
        when(spuService.getBySpuId(SPU_ID)).thenReturn(spu(1, 0L));
        when(categoryMapper.getByIdAndShopId(10L, 0L)).thenReturn(enabledCategory());
        when(skuService.getSkuBySkuId(SKU_ID)).thenReturn(null);

        ProductAvailabilityVO result = service.checkAvailability(SPU_ID, SKU_ID, 1);

        assertFalse(result.getAvailable());
        assertNull(result.getSkuPriceFee());
        assertEquals(0, result.getAvailableStock());
        assertEquals("商品规格已不存在，无法购买", result.getUnavailableReason());
    }

    @Test
    void requiresActivePlatformAndMerchantCategories() {
        SpuVO spu = spu(1, 77L);
        spu.setShopCategoryId(20L);
        when(spuService.getBySpuId(SPU_ID)).thenReturn(spu);
        ShopDetailVO shop = new ShopDetailVO();
        shop.setShopId(77L);
        shop.setShopStatus(1);
        when(shopClient.getShopDetailByShopIdAndShopName(Collections.singletonList(77L), ""))
                .thenReturn(ServerResponseEntity.success(Collections.singletonList(shop)));
        when(categoryMapper.getByIdAndShopId(10L, 0L)).thenReturn(enabledCategory());
        CategoryVO inactiveMerchantCategory = new CategoryVO();
        inactiveMerchantCategory.setStatus(0);
        when(categoryMapper.getByIdAndShopId(20L, 77L)).thenReturn(inactiveMerchantCategory);

        ProductAvailabilityVO result = service.getSpuSaleability(SPU_ID);

        assertEquals(ProductSaleStatusEnum.CATEGORY_DISABLED.name(), result.getSaleStatus());
        assertEquals("店铺商品分类已停用，暂不可购买", result.getUnavailableReason());
    }

    @Test
    void draftRejectedAndLegacyRowsAreNeverSellableEvenIfLegacyStatusSaysEnabled() {
        SpuVO spu = spu(1, 0L);
        when(spuService.getBySpuId(SPU_ID)).thenReturn(spu);

        for (String reviewStatus : new String[]{"DRAFT", "REJECTED", "LEGACY_UNVERIFIED", null}) {
            spu.setReviewStatus(reviewStatus);
            ProductAvailabilityVO result = service.getSpuSaleability(SPU_ID);
            assertFalse(result.getAvailable(), "reviewStatus=" + reviewStatus);
            assertNotEquals(ProductSaleStatusEnum.ON_SALE.name(), result.getSaleStatus());
        }
        assertEquals(ProductSaleStatusEnum.REJECTED.name(), serviceStatus(spu, "REJECTED"));
    }

    @Test
    void approvedProductMustAlsoBeExplicitlyOnSale() {
        SpuVO spu = spu(0, 0L);
        spu.setReviewStatus("APPROVED");
        when(spuService.getBySpuId(SPU_ID)).thenReturn(spu);

        ProductAvailabilityVO result = service.getSpuSaleability(SPU_ID);

        assertFalse(result.getAvailable());
        assertEquals(ProductSaleStatusEnum.OFF_SHELF.name(), result.getSaleStatus());
    }

    @Test
    void deletedProductCannotBeMadeAvailableByAnApprovedReviewState() {
        SpuVO spu = spu(-1, 0L);
        spu.setReviewStatus("APPROVED");
        when(spuService.getBySpuId(SPU_ID)).thenReturn(spu);

        ProductAvailabilityVO result = service.getSpuSaleability(SPU_ID);

        assertFalse(result.getAvailable());
        assertEquals(ProductSaleStatusEnum.DELETED.name(), result.getSaleStatus());
    }

    private SpuVO spu(int status, long shopId) {
        SpuVO spu = new SpuVO();
        spu.setSpuId(SPU_ID);
        spu.setStatus(status);
        spu.setShopId(shopId);
        spu.setCategoryId(10L);
        spu.setReviewStatus("APPROVED");
        return spu;
    }

    private String serviceStatus(SpuVO spu, String reviewStatus) {
        spu.setReviewStatus(reviewStatus);
        return service.getSpuSaleability(SPU_ID).getSaleStatus();
    }

    private CategoryVO enabledCategory() {
        CategoryVO category = new CategoryVO();
        category.setStatus(1);
        return category;
    }

    private void setField(String fieldName, Object value) throws Exception {
        Field field = ProductAvailabilityServiceImpl.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(service, value);
    }
}
