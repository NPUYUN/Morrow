package com.mall4j.cloud.api.biz.feign;

import com.mall4j.cloud.api.biz.dto.ProductFileMetadataQuery;
import com.mall4j.cloud.api.biz.vo.ProductFileMetadataVO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

@FeignClient(value = "mall4cloud-biz", contextId = "productFileMetadata")
public interface ProductFileFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/attach_file/product_metadata")
    ServerResponseEntity<List<ProductFileMetadataVO>> getProductFileMetadata(@RequestBody ProductFileMetadataQuery query);
}
