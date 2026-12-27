package com.mall4j.cloud.product.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.biz.vo.ProductFileMetadataVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.ProductSkuWriteDTO;
import com.mall4j.cloud.product.dto.ProductWriteDTO;
import com.mall4j.cloud.product.dto.SpuDTO;
import com.mall4j.cloud.product.service.ProductFileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProductWriteAdapterTest {
    private ProductWriteAdapter adapter;
    private ProductFileService fileService;

    @BeforeEach
    void setUp() {
        adapter = new ProductWriteAdapter();
        fileService = mock(ProductFileService.class);
        ReflectionTestUtils.setField(adapter, "productFileService", fileService);
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(71L); identity.setSysType(SysTypeEnum.MULTISHOP.value()); identity.setTenantId(81L);
        AuthUserContext.set(identity);
        ProductFileMetadataVO file = new ProductFileMetadataVO();
        file.setFileId(501L); file.setShopId(81L); file.setReady(true);
        file.setFilePath("2026/11/30/0123456789abcdef0123456789abcdef");
        file.setFileUrl("https://cdn.example.test/product.jpg");
        when(fileService.requireOwnedProductImages(81L, List.of(501L))).thenReturn(Map.of(501L, file));
    }

    @AfterEach
    void clearIdentity() { AuthUserContext.clean(); }

    @Test
    void derivesSpuPricesFromSkuAndRetainsAttachmentIdsAndInitialStock() {
        ProductWriteDTO request = productRequest();
        request.setOriginPlace(" 陕西 ");
        request.setLaunchDate("2026-12-01");
        ProductSkuWriteDTO first = request.getSkuList().get(0);
        first.setPriceFee(2400L); first.setMarketPriceFee(3000L); first.setInitialStock(3);
        ProductSkuWriteDTO second = sku("第二规格", "MR-002", 1700L, 2200L, 2);
        second.setProperties("进阶版");
        request.setSkuList(List.of(first, second));

        SpuDTO result = adapter.toCreate(request);

        assertEquals(1700L, result.getPriceFee());
        assertEquals(2200L, result.getMarketPriceFee());
        assertEquals(5, result.getTotalStock());
        assertEquals(501L, result.getMainImgFileId());
        assertEquals("501", result.getImageFileIds());
        assertEquals("陕西", result.getOriginPlace());
        assertEquals("2026-12-01", result.getLaunchDate());
        assertEquals(501L, result.getSkuList().get(0).getImgFileId());
        assertEquals(3, result.getSkuList().get(0).getStock());
    }

    @Test
    void unsupportedMemberPriceIsRejectedAsAFieldInsteadOfInventingAValue() {
        ProductWriteDTO request = productRequest();
        request.getSkuList().get(0).setMemberPrices(List.of(Map.of("levelId", "1", "priceFee", 1000)));

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> adapter.toCreate(request));

        assertEquals("VALIDATION_FAILED", error.getCode());
        assertEquals("skuList.memberPrices", error.getFieldErrors().get(0).field());
    }

    @Test
    void rejectsImpossibleCatalogLaunchDate() {
        ProductWriteDTO request = productRequest();
        request.setLaunchDate("2026-02-30");

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> adapter.toCreate(request));

        assertEquals("VALIDATION_FAILED", error.getCode());
        assertEquals("launchDate", error.getFieldErrors().get(0).field());
    }

    @Test
    void legacyScalarIsRejectedWhileExplicitGradePricesArePreserved() throws Exception {
        assertThrows(JsonProcessingException.class, () -> new ObjectMapper().readValue(
                "{\"memberPriceFee\":1000}", ProductSkuWriteDTO.class));
        ProductWriteDTO request = productRequest();
        List<Object> prices = List.of(Map.of("memberLevelId", "1", "priceFee", 1000L));
        request.getSkuList().get(0).setMemberPrices(prices);
        SpuDTO result = adapter.toCreate(request);
        assertEquals(prices, result.getSkuList().get(0).getMemberPrices());
        assertEquals(1900L, result.getSkuList().get(0).getPriceFee());
        assertEquals(4, result.getSkuList().get(0).getStock());
    }

    @Test
    void rejectsNonLoopbackHttpAttachmentUrl() {
        ProductFileMetadataVO file = new ProductFileMetadataVO();
        file.setFileId(501L); file.setShopId(81L); file.setReady(true);
        file.setFilePath("/2026/11/30/0123456789abcdef0123456789abcdef");
        file.setFileUrl("http://media.example.test/product.jpg");
        when(fileService.requireOwnedProductImages(81L, List.of(501L))).thenReturn(Map.of(501L, file));

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> adapter.toCreate(productRequest()));

        assertEquals("FILE_NOT_READY", error.getCode());
    }

    @Test
    void writeDtosRejectNumericIdsFractionalMoneyAndUnknownFields() {
        ObjectMapper mapper = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

        assertThrows(JsonProcessingException.class,
                () -> mapper.readValue("{\"categoryId\":123}", ProductWriteDTO.class));
        assertThrows(JsonProcessingException.class,
                () -> mapper.readValue("{\"priceFee\":12.5}", ProductSkuWriteDTO.class));
        assertThrows(JsonProcessingException.class,
                () -> mapper.readValue("{\"name\":123}", ProductWriteDTO.class));
        assertThrows(JsonProcessingException.class,
                () -> mapper.readValue("{\"seq\":1.5}", ProductWriteDTO.class));
        assertThrows(JsonProcessingException.class,
                () -> mapper.readValue("{\"supportsSevenDay\":\"true\"}", ProductWriteDTO.class));
        assertThrows(JsonProcessingException.class,
                () -> mapper.readValue("{\"unexpected\":true}", ProductWriteDTO.class));
    }

    private ProductWriteDTO productRequest() {
        ProductWriteDTO request = new ProductWriteDTO();
        request.setName("合成课程"); request.setSellingPoint("测试");
        request.setCategoryId("1001"); request.setShopCategoryId("1002"); request.setBrandId(null);
        request.setMainImgFileId("501"); request.setImageFileIds(List.of("501"));
        request.setDetail("课程详情"); request.setSpuAttrValues(List.of());
        request.setSkuList(List.of(sku("标准版", "MR-001", 1900L, 2500L, 4)));
        request.setSeq(1); request.setSupportsSevenDay(false);
        return request;
    }

    private ProductSkuWriteDTO sku(String name, String merchantCode, Long price, Long marketPrice, Integer stock) {
        ProductSkuWriteDTO sku = new ProductSkuWriteDTO();
        sku.setSkuName(name); sku.setProperties("标准版"); sku.setPriceFee(price);
        sku.setMarketPriceFee(marketPrice); sku.setInitialStock(stock); sku.setMerchantCode(merchantCode);
        return sku;
    }
}
