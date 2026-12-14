package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.api.multishop.feign.IndexImgFeignClient;
import com.mall4j.cloud.api.product.vo.SkuVO;
import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.dto.SkuDTO;
import com.mall4j.cloud.product.dto.SpuDTO;
import com.mall4j.cloud.product.mapper.ProductReviewMapper;
import com.mall4j.cloud.product.mapper.SpuMapper;
import com.mall4j.cloud.product.model.Spu;
import com.mall4j.cloud.product.model.SpuReviewState;
import com.mall4j.cloud.product.service.*;
import io.seata.spring.annotation.GlobalTransactional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProductImageReferenceTest {
    @BeforeEach
    void identity() {
        UserInfoInTokenBO actor = new UserInfoInTokenBO();
        actor.setSysType(1); actor.setUserId(41L); actor.setTenantId(301L);
        AuthUserContext.set(actor);
    }

    @AfterEach
    void clear() { AuthUserContext.clean(); }

    @Test
    void fullImageSetIsClaimedInSortedNineItemBatchesBeforeRemovedImagesAreReleased() {
        FileReferenceFeignClient bridge = mock(FileReferenceFeignClient.class);
        ProductFileServiceImpl service = new ProductFileServiceImpl();
        ReflectionTestUtils.setField(service, "fileReferenceFeignClient", bridge);
        when(bridge.claim(any())).thenAnswer(call -> {
            FileReferenceRequest request = call.getArgument(0);
            return ServerResponseEntity.success(request.getFileIds().stream().map(this::ready).toList());
        });
        when(bridge.release(any())).thenReturn(ServerResponseEntity.success());
        List<Long> ids = LongStream.rangeClosed(1, 20).boxed().sorted(java.util.Comparator.reverseOrder()).toList();

        service.synchronizeProductImages(701L, 301L, ids, List.of(1L, 20L, 99L));

        ArgumentCaptor<FileReferenceRequest> requests = ArgumentCaptor.forClass(FileReferenceRequest.class);
        var order = inOrder(bridge);
        order.verify(bridge, times(3)).claim(requests.capture());
        order.verify(bridge).release(requests.capture());
        assertEquals(List.of(9, 9, 2, 1), requests.getAllValues().stream().map(row -> row.getFileIds().size()).toList());
        assertEquals(LongStream.rangeClosed(1, 20).boxed().toList(), requests.getAllValues().subList(0, 3)
                .stream().flatMap(row -> row.getFileIds().stream()).toList());
        assertEquals(List.of(99L), requests.getValue().getFileIds());
        for (FileReferenceRequest request : requests.getAllValues()) {
            assertEquals("PRODUCT", request.getScene()); assertEquals("PRODUCT_IMAGE", request.getReferenceType());
            assertEquals("701", request.getReferenceId()); assertEquals(1, request.getOwnerSysType());
            assertEquals(41L, request.getOwnerUserId()); assertEquals(301L, request.getTenantId());
        }
    }

    @Test
    void failedNewClaimDoesNotReleaseTheProductsCurrentImages() {
        FileReferenceFeignClient bridge = mock(FileReferenceFeignClient.class);
        ProductFileServiceImpl service = new ProductFileServiceImpl();
        ReflectionTestUtils.setField(service, "fileReferenceFeignClient", bridge);
        when(bridge.claim(any())).thenReturn(ServerResponseEntity.fail("FILE_NOT_READY", "not ready"));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.synchronizeProductImages(701L, 301L, List.of(2L), List.of(1L)));

        assertEquals("FILE_NOT_READY", error.getCode());
        verify(bridge, never()).release(any());
    }

    @Test
    void productCreationClaimsMainGalleryAndSkuImagesUsingTheAllocatedProductId() {
        SpuServiceImpl service = new SpuServiceImpl();
        SpuMapper products = mock(SpuMapper.class);
        ProductReviewMapper history = mock(ProductReviewMapper.class);
        ProductFileService files = mock(ProductFileService.class);
        ReflectionTestUtils.setField(service, "spuMapper", products);
        ReflectionTestUtils.setField(service, "productReviewMapper", history);
        ReflectionTestUtils.setField(service, "productFileService", files);
        ReflectionTestUtils.setField(service, "spuAttrValueService", mock(SpuAttrValueService.class));
        ReflectionTestUtils.setField(service, "spuDetailService", mock(SpuDetailService.class));
        ReflectionTestUtils.setField(service, "spuExtensionService", mock(SpuExtensionService.class));
        ReflectionTestUtils.setField(service, "skuService", mock(SkuService.class));
        doAnswer(call -> { ((Spu) call.getArgument(0)).setSpuId(701L); return null; }).when(products).save(any());
        when(history.insertHistory(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(1);
        SpuDTO request = new SpuDTO(); request.setMainImgFileId(81L); request.setImageFileIds("81,82");
        request.setSpuAttrValues(List.of()); request.setTotalStock(3); request.setDetail("detail");
        SkuDTO sku = new SkuDTO(); sku.setImgFileId(83L); request.setSkuList(List.of(sku));

        service.save(request);

        assertEquals(701L, request.getSpuId());
        verify(files).synchronizeProductImages(701L, 301L, List.of(81L, 82L, 83L), List.of());
    }

    @Test
    void deletingProductReleasesGalleryAndSkuImagesAfterSuccessfulBusinessDeletion() {
        SpuServiceImpl service = new SpuServiceImpl();
        SpuMapper products = mock(SpuMapper.class);
        ProductReviewMapper history = mock(ProductReviewMapper.class);
        ProductFileService files = mock(ProductFileService.class);
        SkuService skus = mock(SkuService.class);
        IndexImgFeignClient index = mock(IndexImgFeignClient.class);
        ReflectionTestUtils.setField(service, "spuMapper", products);
        ReflectionTestUtils.setField(service, "productReviewMapper", history);
        ReflectionTestUtils.setField(service, "productFileService", files);
        ReflectionTestUtils.setField(service, "skuService", skus);
        ReflectionTestUtils.setField(service, "indexImgFeignClient", index);
        SpuReviewState state = new SpuReviewState(); state.setSpuId(701L); state.setShopId(301L);
        state.setStatus(0); state.setVersion(1); state.setReviewStatus("DRAFT");
        when(history.getStateForUpdate(701L)).thenReturn(state);
        when(history.markDeleted(701L, 301L, 1)).thenReturn(1);
        when(history.insertHistory(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(1);
        SpuVO product = new SpuVO(); product.setMainImgFileId(81L); product.setImageFileIds("81,82");
        when(products.getBySpuId(701L)).thenReturn(product);
        SkuVO sku = new SkuVO(); sku.setImgFileId(83L);
        when(skus.listBySpuIdAndExtendInfo(701L)).thenReturn(List.of(sku));
        when(index.deleteBySpuId(701L, 301L)).thenReturn(ServerResponseEntity.success());

        service.deleteById(701L);

        var order = inOrder(skus, index, files);
        order.verify(skus).listBySpuIdAndExtendInfo(701L);
        order.verify(skus).deleteBySpuId(701L);
        order.verify(index).deleteBySpuId(701L, 301L);
        order.verify(files).synchronizeProductImages(701L, 301L, List.of(), List.of(81L, 82L, 83L));
    }

    @Test
    void productAndFileMutationsUseBothLocalAndGlobalRollbackBoundaries() throws Exception {
        for (String method : List.of("save", "update", "updateSpuOrSku")) {
            var operation = SpuServiceImpl.class.getMethod(method, SpuDTO.class);
            assertNotNull(operation.getAnnotation(GlobalTransactional.class));
            assertNotNull(operation.getAnnotation(Transactional.class));
        }
    }

    private FileReferenceVO ready(Long id) {
        FileReferenceVO file = new FileReferenceVO(); file.setFileId(id); file.setScene("PRODUCT");
        file.setStatus("READY"); file.setUrl("https://files.example.test/" + id + ".png"); return file;
    }
}
