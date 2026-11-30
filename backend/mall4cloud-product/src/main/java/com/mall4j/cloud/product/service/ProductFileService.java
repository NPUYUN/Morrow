package com.mall4j.cloud.product.service;

import com.mall4j.cloud.api.biz.vo.ProductFileMetadataVO;

import java.util.List;
import java.util.Map;

public interface ProductFileService {
    Map<Long, ProductFileMetadataVO> requireOwnedProductImages(Long shopId, List<Long> fileIds);
}
