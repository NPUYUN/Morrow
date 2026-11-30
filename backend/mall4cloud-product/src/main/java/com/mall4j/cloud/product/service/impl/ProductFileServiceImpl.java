package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.api.biz.dto.ProductFileMetadataQuery;
import com.mall4j.cloud.api.biz.feign.ProductFileFeignClient;
import com.mall4j.cloud.api.biz.vo.ProductFileMetadataVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.ProductFileService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

@Service
public class ProductFileServiceImpl implements ProductFileService {
    @Autowired private ProductFileFeignClient productFileFeignClient;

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
