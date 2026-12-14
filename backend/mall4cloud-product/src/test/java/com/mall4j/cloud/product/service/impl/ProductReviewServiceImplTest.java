package com.mall4j.cloud.product.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.product.constant.ProductSaleStatusEnum;
import com.mall4j.cloud.api.product.vo.ProductAvailabilityVO;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.api.multishop.feign.ShopDetailFeignClient;
import com.mall4j.cloud.api.multishop.vo.ShopDetailVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.ProductStatusInput;
import com.mall4j.cloud.product.dto.ReviewDecisionDTO;
import com.mall4j.cloud.product.dto.VersionInput;
import com.mall4j.cloud.product.mapper.ProductReviewMapper;
import com.mall4j.cloud.product.mapper.SkuStockMapper;
import com.mall4j.cloud.product.mapper.SkuMapper;
import com.mall4j.cloud.product.mapper.SpuMapper;
import com.mall4j.cloud.product.mapper.SpuExtensionMapper;
import com.mall4j.cloud.product.model.SpuReviewOperation;
import com.mall4j.cloud.product.model.SpuReviewState;
import com.mall4j.cloud.product.model.SpuExtension;
import com.mall4j.cloud.product.service.CategoryService;
import com.mall4j.cloud.product.service.ProductAvailabilityService;
import com.mall4j.cloud.product.service.SkuService;
import com.mall4j.cloud.product.service.SpuService;
import com.mall4j.cloud.product.vo.ProductAdminVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProductReviewServiceImplTest {
    private static final long SPU_ID = 91001L;
    private static final long SHOP_ID = 92001L;
    private static final String KEY = "review-key-00000001";

    private ProductReviewServiceImpl service;
    private ProductReviewMapper reviewMapper;
    private SpuService spuService;
    private SkuService skuService;
    private SpuMapper spuMapper;
    private SkuMapper skuMapper;
    private SpuExtensionMapper spuExtensionMapper;
    private PermissionFeignClient permissionClient;
    private ShopDetailFeignClient shopClient;
    private ProductAvailabilityService availabilityService;
    private org.springframework.jdbc.core.JdbcTemplate memberPriceJdbc;

    @BeforeEach
    void setUp() {
        service = new ProductReviewServiceImpl();
        reviewMapper = mock(ProductReviewMapper.class);
        spuService = mock(SpuService.class);
        skuService = mock(SkuService.class);
        spuMapper = mock(SpuMapper.class);
        skuMapper = mock(SkuMapper.class);
        spuExtensionMapper = mock(SpuExtensionMapper.class);
        permissionClient = mock(PermissionFeignClient.class);
        shopClient = mock(ShopDetailFeignClient.class);
        availabilityService = mock(ProductAvailabilityService.class);
        ReflectionTestUtils.setField(service, "reviewMapper", reviewMapper);
        ReflectionTestUtils.setField(service, "spuService", spuService);
        ReflectionTestUtils.setField(service, "skuService", skuService);
        ReflectionTestUtils.setField(service, "spuMapper", spuMapper);
        ReflectionTestUtils.setField(service, "skuMapper", skuMapper);
        ReflectionTestUtils.setField(service, "spuExtensionMapper", spuExtensionMapper);
        ReflectionTestUtils.setField(service, "skuStockMapper", mock(SkuStockMapper.class));
        ReflectionTestUtils.setField(service, "availabilityService", availabilityService);
        ReflectionTestUtils.setField(service, "categoryService", mock(CategoryService.class));
        ReflectionTestUtils.setField(service, "shopDetailFeignClient", shopClient);
        ReflectionTestUtils.setField(service, "permissionFeignClient", permissionClient);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper().registerModule(new JavaTimeModule()));
        var memberSource = new org.h2.jdbcx.JdbcDataSource();
        memberSource.setURL("jdbc:h2:mem:" + java.util.UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        memberPriceJdbc = new org.springframework.jdbc.core.JdbcTemplate(memberSource);
        memberPriceJdbc.execute("CREATE TABLE sku_member_price(sku_id BIGINT,member_level_id BIGINT,price_fee BIGINT)");
        ReflectionTestUtils.setField(service, "memberPrices", new com.mall4j.cloud.product.service.MemberSkuPriceService(
                memberPriceJdbc, mock(com.mall4j.cloud.api.user.feign.MemberFeignClient.class), new ObjectMapper()));
        when(permissionClient.checkPermission(anyLong(), anyInt(), anyString(), nullable(Integer.class), nullable(Long.class), anyInt()))
                .thenReturn(ServerResponseEntity.success(true));
        when(shopClient.getShopNameByShopId(SHOP_ID)).thenReturn(ServerResponseEntity.success("合成测试店铺"));
        when(spuMapper.getBySpuId(SPU_ID)).thenAnswer(ignored -> product());
        when(skuMapper.listBySpuIdAndExtendInfo(SPU_ID)).thenReturn(List.of());
        when(spuExtensionMapper.getBySpuId(SPU_ID)).thenReturn(null);
        ProductAvailabilityVO availability = new ProductAvailabilityVO();
        availability.setSaleStatus(ProductSaleStatusEnum.OFF_SHELF.name());
        availability.setUnavailableReason("商品已下架，暂不可购买");
        when(availabilityService.getSpuSaleabilityForSnapshot(any(SpuVO.class))).thenReturn(availability);
        when(reviewMapper.insertHistory(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
    }

    @AfterEach
    void clearIdentity() { AuthUserContext.clean(); }

    @Test
    void submitReturnsCurrentSqlVersionAfterAnEarlierDraftRead() {
        identity(SysTypeEnum.MULTISHOP.value(), SHOP_ID);
        SpuVO old = product(); old.setReviewStatus("DRAFT"); old.setVersion(1);
        AtomicReference<SpuVO> currentSql = new AtomicReference<>(old);
        when(spuService.getBySpuId(SPU_ID)).thenReturn(old);
        when(spuMapper.getBySpuId(SPU_ID)).thenAnswer(ignored -> currentSql.get());
        when(reviewMapper.getStateForUpdate(SPU_ID)).thenReturn(state(SHOP_ID, "DRAFT", 1, 0));
        when(reviewMapper.updateReviewState(SPU_ID, 1, "PENDING", 3, null)).thenAnswer(ignored -> {
            SpuVO pending = product();
            pending.setReviewStatus("PENDING"); pending.setStatus(3); pending.setVersion(2);
            currentSql.set(pending);
            return 1;
        });

        assertEquals("DRAFT", service.getProductAdmin(SPU_ID).getReviewStatus());
        ProductAdminVO result = service.submitReview(SPU_ID_STRING(), version(1));

        assertEquals("PENDING", result.getReviewStatus());
        assertEquals("REVIEWING", result.getSaleStatus());
        assertEquals(2, result.getVersion());
        verify(spuService, never()).getBySpuId(SPU_ID);
        verify(availabilityService).getSpuSaleabilityForSnapshot(same(currentSql.get()));
    }

    @Test
    void adminProjectionReadsSkuAndExtensionFromCurrentSqlInsteadOfCaches() {
        SkuVO currentSku = new SkuVO();
        currentSku.setSkuId(99001L); currentSku.setSpuId(SPU_ID); currentSku.setSkuName("当前规格");
        currentSku.setPriceFee(1300L); currentSku.setMarketPriceFee(1900L);
        when(skuMapper.listBySpuIdAndExtendInfo(SPU_ID)).thenReturn(List.of(currentSku));
        SpuExtension currentExtension = new SpuExtension();
        currentExtension.setActualStock(17); currentExtension.setSaleNum(15);
        when(spuExtensionMapper.getBySpuId(SPU_ID)).thenReturn(currentExtension);
        memberPriceJdbc.update("INSERT INTO sku_member_price VALUES(99001,88,1100)");

        ProductAdminVO result = service.getProductAdmin(SPU_ID);

        assertEquals("99001", result.getSkus().get(0).get("skuId"));
        assertEquals(17, result.getTotalStock());
        assertEquals(15, result.getSaleNum());
        var editable = (List<Map<String, Object>>) result.getEditable().get("skuList");
        assertEquals(List.of(Map.of("memberLevelId", "88", "priceFee", 1100L)), editable.get(0).get("memberPrices"));
        memberPriceJdbc.update("UPDATE sku_member_price SET price_fee=1200 WHERE sku_id=99001");
        var refreshed = (List<Map<String, Object>>) service.getProductAdmin(SPU_ID).getEditable().get("skuList");
        assertEquals(List.of(Map.of("memberLevelId", "88", "priceFee", 1200L)), refreshed.get(0).get("memberPrices"));
        assertEquals(1300L, result.getSkus().get(0).get("priceFee"));
        verify(spuExtensionMapper, times(2)).getBySpuId(SPU_ID);
        verify(skuService, never()).listBySpuIdAndExtendInfo(SPU_ID);
        verify(spuService, never()).getSpuExtension(SPU_ID);
    }

    @Test
    void productDetailDoesNotInventUnavailableReviewStatistics() throws Exception {
        ProductAdminVO response = service.getProductAdmin(SPU_ID);

        assertNull(response.getReviewSummary());
        assertNull(response.getSaleNum());
        assertEquals("REVIEW_SERVICE_UNAVAILABLE", response.getReviewSummaryUnavailableReason());
        var json = new ObjectMapper().registerModule(new JavaTimeModule()).valueToTree(response);
        assertTrue(json.has("reviewSummary"));
        assertTrue(json.get("reviewSummary").isNull());
        assertEquals("REVIEW_SERVICE_UNAVAILABLE", json.get("reviewSummaryUnavailableReason").asText());
    }

    @Test
    void deniedPermissionRemainsForbiddenInsteadOfServiceUnavailable() {
        identity(SysTypeEnum.PLATFORM.value(), null);
        ServerResponseEntity<Boolean> denied = new ServerResponseEntity<>();
        denied.setCode("FORBIDDEN");
        denied.setMsg("当前账号无权访问该资源");
        when(permissionClient.checkPermission(anyLong(), anyInt(), anyString(), nullable(Integer.class), nullable(Long.class), anyInt()))
                .thenReturn(denied);

        ApiV1Exception error = assertThrows(ApiV1Exception.class, service::assertAdminProductRead);

        assertEquals("FORBIDDEN", error.getCode());
        verifyNoInteractions(reviewMapper);
    }

    @Test
    void platformReviewRejectsMerchantIdentityBeforeReadingProduct() {
        identity(SysTypeEnum.MULTISHOP.value(), SHOP_ID);

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.review(SPU_ID_STRING(), KEY, approve(1)));

        assertEquals("FORBIDDEN", error.getCode());
        verifyNoInteractions(reviewMapper);
    }

    @Test
    void productDetailRejectsConsumerAndChecksPlatformProductReadPermission() {
        identity(SysTypeEnum.ORDINARY.value(), null);
        ApiV1Exception consumerError = assertThrows(ApiV1Exception.class, service::assertAdminProductRead);
        assertEquals("FORBIDDEN", consumerError.getCode());
        verifyNoInteractions(permissionClient);

        identity(SysTypeEnum.PLATFORM.value(), null);
        service.assertAdminProductRead();
        verify(permissionClient).checkPermission(42L, SysTypeEnum.PLATFORM.value(), "/admin/spu",
                0, null, 1);
    }

    @Test
    void merchantCannotSubmitAnotherShopsProduct() {
        identity(SysTypeEnum.MULTISHOP.value(), SHOP_ID);
        when(reviewMapper.getStateForUpdate(SPU_ID)).thenReturn(state(999L, "DRAFT", 3, 0));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.submitReview(SPU_ID_STRING(), version(3)));

        assertEquals("NOT_FOUND", error.getCode());
        verify(reviewMapper, never()).updateReviewState(any(), any(), any(), any(), any());
        verify(reviewMapper, never()).insertHistory(any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void staleMerchantVersionCannotSubmitForReview() {
        identity(SysTypeEnum.MULTISHOP.value(), SHOP_ID);
        when(reviewMapper.getStateForUpdate(SPU_ID)).thenReturn(state(SHOP_ID, "DRAFT", 4, 0));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.submitReview(SPU_ID_STRING(), version(3)));

        assertEquals("VERSION_CONFLICT", error.getCode());
        verify(reviewMapper, never()).updateReviewState(any(), any(), any(), any(), any());
    }

    @Test
    void deletedProductIsHiddenFromReviewTransitions() {
        identity(SysTypeEnum.MULTISHOP.value(), SHOP_ID);
        when(reviewMapper.getStateForUpdate(SPU_ID)).thenReturn(state(SHOP_ID, "DRAFT", 3, -1));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.submitReview(SPU_ID_STRING(), version(3)));

        assertEquals("NOT_FOUND", error.getCode());
        verify(reviewMapper, never()).updateReviewState(any(), any(), any(), any(), any());
    }

    @Test
    void reviewUsesSingleConsumeIdempotencyAndRejectsChangedRequestUnderSameKey() throws Exception {
        identity(SysTypeEnum.PLATFORM.value(), null);
        AtomicReference<SpuReviewState> state = new AtomicReference<>(state(SHOP_ID, "PENDING", 4, 3));
        SpuVO staleCached = product(); staleCached.setReviewStatus("PENDING"); staleCached.setVersion(4);
        when(spuService.getBySpuId(SPU_ID)).thenReturn(staleCached);
        when(spuMapper.getBySpuId(SPU_ID)).thenAnswer(ignored -> {
            SpuVO current = product();
            current.setReviewStatus(state.get().getReviewStatus());
            current.setStatus(state.get().getStatus()); current.setVersion(state.get().getVersion());
            return current;
        });
        AtomicReference<SpuReviewOperation> operation = new AtomicReference<>();
        when(reviewMapper.insertOperation(eq(SysTypeEnum.PLATFORM.value()), eq(42L), eq("REVIEW"), eq(SPU_ID),
                eq(KEY), anyString())).thenAnswer(invocation -> {
            if (operation.get() == null) {
                SpuReviewOperation newOperation = new SpuReviewOperation();
                newOperation.setRequestHash(invocation.getArgument(5));
                newOperation.setStatus("PROCESSING");
                operation.set(newOperation);
            }
            return 1;
        });
        when(reviewMapper.getOperationForUpdate(eq(SysTypeEnum.PLATFORM.value()), eq(42L), eq("REVIEW"), eq(SPU_ID), eq(KEY)))
                .thenAnswer(ignored -> operation.get());
        when(reviewMapper.completeOperation(eq(SysTypeEnum.PLATFORM.value()), eq(42L), eq("REVIEW"), eq(SPU_ID),
                eq(KEY), anyString(), anyString())).thenAnswer(invocation -> {
            SpuReviewOperation current = operation.get();
            current.setStatus("COMPLETED");
            current.setResultJson(invocation.getArgument(6));
            return 1;
        });
        when(reviewMapper.getStateForUpdate(SPU_ID)).thenAnswer(ignored -> state.get());
        when(reviewMapper.updateReviewState(eq(SPU_ID), eq(4), eq("APPROVED"), eq(0), isNull())).thenAnswer(ignored -> {
            state.set(state(SHOP_ID, "APPROVED", 5, 0));
            return 1;
        });

        ProductAdminVO first = service.review(SPU_ID_STRING(), KEY, approve(4));
        ProductAdminVO retried = service.review(SPU_ID_STRING(), KEY, approve(4));

        assertEquals("APPROVED", first.getReviewStatus());
        assertEquals(5, first.getVersion());
        assertEquals(5, retried.getVersion());
        var persisted = new ObjectMapper().readTree(operation.get().getResultJson());
        assertEquals(5, persisted.get("version").asInt());
        assertEquals("APPROVED", persisted.get("reviewStatus").asText());
        verify(spuService, never()).getBySpuId(SPU_ID);
        assertEquals(first.getSpuId(), retried.getSpuId());
        verify(reviewMapper, times(1)).updateReviewState(SPU_ID, 4, "APPROVED", 0, null);
        verify(reviewMapper, times(1)).insertHistory(eq(SPU_ID), eq(SHOP_ID), eq(42L), eq(SysTypeEnum.PLATFORM.value()),
                eq("REVIEW_APPROVE"), eq("PENDING"), eq("APPROVED"), eq(""), eq(5), eq(KEY));

        ReviewDecisionDTO changed = approve(4);
        changed.setReason("different request");
        ApiV1Exception conflict = assertThrows(ApiV1Exception.class,
                () -> service.review(SPU_ID_STRING(), KEY, changed));
        assertEquals("IDEMPOTENCY_CONFLICT", conflict.getCode());
        verify(reviewMapper, times(1)).updateReviewState(SPU_ID, 4, "APPROVED", 0, null);
    }

    @Test
    void rejectedProductCannotBePublishedAndRoleScopedPermissionIsChecked() {
        identity(SysTypeEnum.MULTISHOP.value(), SHOP_ID);
        when(reviewMapper.getStateForUpdate(SPU_ID)).thenReturn(state(SHOP_ID, "REJECTED", 6, 0));
        ProductStatusInput request = new ProductStatusInput();
        request.setSpuId(SPU_ID_STRING());
        request.setVersion(6);
        request.setStatus(1);
        request.setReason("重新提交审核后再上架");

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.changeSaleStatus(request));

        assertEquals("PRODUCT_REVIEW_REQUIRED", error.getCode());
        verify(permissionClient).checkPermission(42L, SysTypeEnum.MULTISHOP.value(), "/admin/spu/prod_status",
                0, SHOP_ID, 3);
        verify(reviewMapper, never()).updateReviewState(any(), any(), any(), any(), any());
    }

    @Test
    void approvedProductCanBePublishedOnlyAfterLiveCategoryAndShopChecks() {
        identity(SysTypeEnum.MULTISHOP.value(), SHOP_ID);
        when(reviewMapper.getStateForUpdate(SPU_ID)).thenReturn(state(SHOP_ID, "APPROVED", 6, 0));
        com.mall4j.cloud.api.product.vo.CategoryVO enabled = new com.mall4j.cloud.api.product.vo.CategoryVO();
        enabled.setStatus(1);
        when(((CategoryService) ReflectionTestUtils.getField(service, "categoryService"))
                .getByIdForShop(10L, 0L, false)).thenReturn(enabled);
        when(((CategoryService) ReflectionTestUtils.getField(service, "categoryService"))
                .getByIdForShop(20L, SHOP_ID, false)).thenReturn(enabled);
        ShopDetailVO shop = new ShopDetailVO(); shop.setShopId(SHOP_ID); shop.setShopStatus(1);
        when(shopClient.getShopDetailByShopIdAndShopName(List.of(SHOP_ID), ""))
                .thenReturn(ServerResponseEntity.success(List.of(shop)));
        when(reviewMapper.updateReviewState(SPU_ID, 6, "APPROVED", 1, null)).thenReturn(1);
        when(spuMapper.getBySpuId(SPU_ID)).thenAnswer(ignored -> {
            SpuVO current = product(); current.setStatus(1); current.setVersion(7); return current;
        });
        ProductAvailabilityVO availability = new ProductAvailabilityVO();
        availability.setSaleStatus(ProductSaleStatusEnum.ON_SALE.name());
        when(availabilityService.getSpuSaleabilityForSnapshot(any(SpuVO.class))).thenReturn(availability);
        ProductStatusInput request = new ProductStatusInput();
        request.setSpuId(SPU_ID_STRING()); request.setVersion(6); request.setStatus(1);
        request.setReason("库存及资料已确认");

        ProductAdminVO response = service.changeSaleStatus(request);

        assertEquals("ON_SALE", response.getSaleStatus());
        assertEquals(7, response.getVersion());
        verify(reviewMapper).updateReviewState(SPU_ID, 6, "APPROVED", 1, null);
    }

    private SpuVO product() {
        SpuVO spu = new SpuVO();
        spu.setSpuId(SPU_ID);
        spu.setShopId(SHOP_ID);
        spu.setStatus(0);
        spu.setVersion(5);
        spu.setReviewStatus("APPROVED");
        spu.setCategoryId(10L);
        spu.setShopCategoryId(20L);
        spu.setPriceFee(1299L);
        spu.setMarketPriceFee(1999L);
        spu.setName("合成课程");
        spu.setCreateTime(java.util.Date.from(Instant.parse("2026-11-30T00:00:00Z")));
        return spu;
    }

    private SpuReviewState state(long shopId, String reviewStatus, int version, int status) {
        SpuReviewState value = new SpuReviewState();
        value.setSpuId(SPU_ID); value.setShopId(shopId); value.setReviewStatus(reviewStatus);
        value.setVersion(version); value.setStatus(status); return value;
    }

    private ReviewDecisionDTO approve(int version) {
        ReviewDecisionDTO request = new ReviewDecisionDTO();
        request.setVersion(version); request.setDecision("APPROVE"); request.setReason(""); return request;
    }

    private VersionInput version(int version) { VersionInput request = new VersionInput(); request.setVersion(version); return request; }
    private String SPU_ID_STRING() { return String.valueOf(SPU_ID); }

    private void identity(int sysType, Long shopId) {
        UserInfoInTokenBO user = new UserInfoInTokenBO();
        user.setUserId(42L); user.setSysType(sysType); user.setTenantId(shopId); user.setIsAdmin(0);
        AuthUserContext.set(user);
    }
}
