package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.controller.admin.SpuController;
import com.mall4j.cloud.product.dto.SkuDTO;
import com.mall4j.cloud.product.dto.SpuDTO;
import com.mall4j.cloud.product.mapper.SpuMapper;
import com.mall4j.cloud.product.service.SkuService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class SpuWriteBoundaryTest {
    private static final Long SPU_ID = 701L;
    private static final Long SHOP_ID = 301L;
    private SpuServiceImpl service;
    private SpuMapper mapper;
    private SkuService skuService;

    @BeforeEach
    void setUp() {
        service = spy(new SpuServiceImpl());
        mapper = mock(SpuMapper.class);
        skuService = mock(SkuService.class);
        ReflectionTestUtils.setField(service, "spuMapper", mapper);
        ReflectionTestUtils.setField(service, "skuService", skuService);
    }

    @AfterEach
    void clearIdentity() {
        AuthUserContext.clean();
    }

    @Test
    void platformAdministratorCannotUseMerchantMutationServices() {
        identity(SysTypeEnum.PLATFORM.value(), null);
        SpuDTO request = request();
        List<Executable> writes = List.of(
                () -> service.save(request),
                () -> service.update(request),
                () -> service.deleteById(SPU_ID),
                () -> service.updateSpuOrSku(request),
                () -> service.changeSpuStatus(SPU_ID, 1),
                () -> service.batchChangeSpuStatus(List.of(SPU_ID), 0));

        for (Executable write : writes) {
            ApiV1Exception failure = assertThrows(ApiV1Exception.class, write);
            assertEquals("FORBIDDEN", failure.getCode());
        }
        verifyNoInteractions(mapper, skuService);
    }

    @Test
    void platformControllerCannotCreateProductsEvenWithAnAdministratorIdentity() {
        identity(SysTypeEnum.PLATFORM.value(), null);
        SpuController controller = new SpuController();
        ReflectionTestUtils.setField(controller, "spuService", service);

        ApiV1Exception failure = assertThrows(ApiV1Exception.class, () -> controller.save(request()));

        assertEquals("FORBIDDEN", failure.getCode());
        verifyNoInteractions(mapper, skuService);
    }

    @Test
    void platformQuickUpdateIsDeniedBeforeAnyProductOrSkuWrite() {
        identity(SysTypeEnum.PLATFORM.value(), null);
        SpuController controller = new SpuController();
        ReflectionTestUtils.setField(controller, "spuService", service);

        ApiV1Exception failure = assertThrows(ApiV1Exception.class,
                () -> controller.updateSpuData(request()));

        assertEquals("FORBIDDEN", failure.getCode());
        verifyNoInteractions(mapper, skuService);
    }

    @Test
    void merchantCanUpdateOwnProductAndDelegateItsSkuValidation() {
        identity(SysTypeEnum.MULTISHOP.value(), SHOP_ID);
        doReturn(product(SHOP_ID)).when(service).getBySpuId(SPU_ID);

        SpuDTO request = request();
        service.updateSpuOrSku(request);

        verify(skuService).updateAmountOrStock(request);
        verify(mapper).update(argThat(product -> SPU_ID.equals(product.getSpuId())));
    }

    @Test
    void merchantCannotWriteAnotherShopsProduct() {
        identity(SysTypeEnum.MULTISHOP.value(), SHOP_ID);
        doReturn(product(999L)).when(service).getBySpuId(SPU_ID);

        ApiV1Exception failure = assertThrows(ApiV1Exception.class,
                () -> service.updateSpuOrSku(request()));

        assertEquals("NOT_FOUND", failure.getCode());
        verify(mapper, never()).update(any());
        verifyNoInteractions(skuService);
    }

    @Test
    void platformCategoryDisableKeepsItsSeparateScopedCascade() {
        identity(SysTypeEnum.PLATFORM.value(), null);
        when(mapper.listIdsByCidListAndTypeAndShopId(List.of(12L), 1, 0L)).thenReturn(List.of(SPU_ID));
        doNothing().when(service).batchRemoveSpuCacheBySpuId(anyList());

        service.batchChangeSpuStatusByCids(List.of(12L), 0L, 0);

        verify(mapper).batchChangeSpuStatusBySpuIdsAndStatus(List.of(SPU_ID), 0);
    }

    private void identity(Integer systemType, Long shopId) {
        UserInfoInTokenBO user = new UserInfoInTokenBO();
        user.setUserId(41L);
        user.setSysType(systemType);
        user.setTenantId(shopId);
        user.setIsAdmin(1);
        AuthUserContext.set(user);
    }

    private SpuDTO request() {
        SpuDTO request = new SpuDTO();
        request.setSpuId(SPU_ID);
        request.setName("Synthetic product");
        request.setPriceFee(125L);
        SkuDTO sku = new SkuDTO();
        sku.setSkuId(7001L);
        sku.setPriceFee(125L);
        request.setSkuList(List.of(sku));
        return request;
    }

    private SpuVO product(Long shopId) {
        SpuVO product = new SpuVO();
        product.setSpuId(SPU_ID);
        product.setShopId(shopId);
        return product;
    }
}
