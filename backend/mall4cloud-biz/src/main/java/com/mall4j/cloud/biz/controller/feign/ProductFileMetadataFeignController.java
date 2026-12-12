package com.mall4j.cloud.biz.controller.feign;

import com.mall4j.cloud.api.biz.dto.ProductFileMetadataQuery;
import com.mall4j.cloud.api.biz.vo.ProductFileMetadataVO;
import com.mall4j.cloud.biz.service.FileAssetService;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Product writes may reference only this service's scanned READY PRODUCT files. */
@RestController
@RequestMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/attach_file")
public class ProductFileMetadataFeignController {
    private final FileAssetService files;
    public ProductFileMetadataFeignController(FileAssetService files) { this.files = files; }

    @PostMapping("/product_metadata")
    public ServerResponseEntity<List<ProductFileMetadataVO>> productMetadata(@RequestBody ProductFileMetadataQuery query) {
        return ServerResponseEntity.success(files.productMetadata(query));
    }
}
