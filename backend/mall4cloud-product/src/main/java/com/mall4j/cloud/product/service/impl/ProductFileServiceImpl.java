package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.biz.dto.ProductFileMetadataQuery;
import com.mall4j.cloud.api.biz.feign.ProductFileFeignClient;
import com.mall4j.cloud.api.biz.vo.ProductFileMetadataVO;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.feign.FileReferenceFeignClient;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.product.service.ProductFileService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class ProductFileServiceImpl implements ProductFileService {
    @Autowired private ProductFileFeignClient productFileFeignClient;
    @Autowired private FileReferenceFeignClient fileReferenceFeignClient;

    @Override
    public void synchronizeProductImages(Long spuId, Long shopId, List<Long> currentFileIds, List<Long> previousFileIds) {
        UserInfoInTokenBO actor = AuthUserContext.get();
        if (actor == null || !Objects.equals(actor.getSysType(), SysTypeEnum.MULTISHOP.value())
                || actor.getUserId() == null || actor.getUserId() <= 0 || !Objects.equals(actor.getTenantId(), shopId)) {
            throw ApiV1Exception.rejected("FORBIDDEN");
        }
        if (spuId == null || spuId <= 0 || currentFileIds == null || previousFileIds == null
                || currentFileIds.size() > 509 || previousFileIds.size() > 509
                || currentFileIds.stream().anyMatch(id -> id == null || id <= 0)
                || previousFileIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        List<Long> current = currentFileIds.stream().distinct().sorted().toList();
        List<Long> removed = previousFileIds.stream().distinct().filter(id -> !current.contains(id)).sorted().toList();
        // Claim every current image, including SKU-only images. This also repairs missing references
        // on an existing product without ever treating an unverified metadata row as READY.
        for (int offset = 0; offset < current.size(); offset += 9) {
            List<Long> chunk = current.subList(offset, Math.min(current.size(), offset + 9));
            FileReferenceRequest request = productReferenceRequest(spuId, shopId, actor.getUserId(), chunk);
            ServerResponseEntity<List<FileReferenceVO>> response;
            try { response = fileReferenceFeignClient.claim(request); }
            catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
            if (response == null || !response.isSuccess() || response.getData() == null) throw referenceError(response);
            Map<Long, FileReferenceVO> byId = new HashMap<>();
            for (FileReferenceVO row : response.getData()) if (row != null) byId.put(row.getFileId(), row);
            if (byId.size() != chunk.size()) throw ApiV1Exception.rejected("FILE_NOT_READY");
            for (Long fileId : chunk) {
                FileReferenceVO file = byId.get(fileId);
                if (file == null || !"PRODUCT".equals(file.getScene()) || !"READY".equals(file.getStatus())
                        || file.getUrl() == null || file.getUrl().isBlank()) throw ApiV1Exception.rejected("FILE_NOT_READY");
            }
        }
        // Release only after new references are protected; global rollback restores both sides.
        // Single-ID releases let absent pre-FILE metadata remain a harmless legacy no-op.
        for (Long fileId : removed) {
            ServerResponseEntity<Void> response;
            try { response = fileReferenceFeignClient.release(productReferenceRequest(spuId, shopId, actor.getUserId(), List.of(fileId))); }
            catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
            if (response == null || (!response.isSuccess() && !"NOT_FOUND".equals(response.getCode()))) throw referenceError(response);
        }
    }

    private FileReferenceRequest productReferenceRequest(Long spuId, Long shopId, Long actorId, List<Long> ids) {
        FileReferenceRequest request = new FileReferenceRequest();
        request.setFileIds(ids); request.setScene("PRODUCT"); request.setReferenceType("PRODUCT_IMAGE");
        request.setReferenceId(String.valueOf(spuId)); request.setOwnerSysType(SysTypeEnum.MULTISHOP.value());
        request.setOwnerUserId(actorId); request.setTenantId(shopId);
        return request;
    }

    private ApiV1Exception referenceError(ServerResponseEntity<?> response) {
        if (response != null && response.getCode() != null && List.of("NOT_FOUND", "FILE_NOT_READY", "FORBIDDEN", "RESOURCE_IN_USE")
                .contains(response.getCode())) return ApiV1Exception.rejected(response.getCode());
        return ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
    }

    @Override
    public Map<Long, ProductFileMetadataVO> requireOwnedProductImages(Long shopId, List<Long> fileIds) {
        if (shopId == null || shopId <= 0 || fileIds == null || fileIds.isEmpty() || fileIds.size() > 509
                || new HashSet<>(fileIds).size() != fileIds.size()) {
            throw ApiV1Exception.fieldError("VALIDATION_FAILED", "imageFileIds", "图片ID必须为1至9个且不能重复");
        }
        ProductFileMetadataQuery query = new ProductFileMetadataQuery();
        query.setShopId(shopId); query.setFileIds(fileIds);
        ServerResponseEntity<List<ProductFileMetadataVO>> response;
        try { response = productFileFeignClient.getProductFileMetadata(query); }
        catch (RuntimeException exception) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        if (response == null || !response.isSuccess() || response.getData() == null) {
            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        }
        Map<Long, ProductFileMetadataVO> result = new HashMap<>();
        for (ProductFileMetadataVO metadata : response.getData()) {
            if (metadata != null && metadata.getFileId() != null && shopId.equals(metadata.getShopId())) {
                result.put(metadata.getFileId(), metadata);
            }
        }
        for (Long id : fileIds) {
            ProductFileMetadataVO metadata = result.get(id);
            if (metadata == null) throw ApiV1Exception.rejected("NOT_FOUND");
            if (!Boolean.TRUE.equals(metadata.getReady()) || metadata.getFileUrl() == null || metadata.getFilePath() == null) {
                throw ApiV1Exception.rejected("FILE_NOT_READY");
            }
        }
        return result;
    }
}
