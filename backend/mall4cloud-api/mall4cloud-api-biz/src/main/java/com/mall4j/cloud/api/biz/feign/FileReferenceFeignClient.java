package com.mall4j.cloud.api.biz.feign;

import com.mall4j.cloud.api.biz.dto.FileReferenceAccessRequest;
import com.mall4j.cloud.api.biz.dto.FileReferenceRequest;
import com.mall4j.cloud.api.biz.vo.FileReferenceVO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

@FeignClient(value = "mall4cloud-biz", contextId = "verifiedFileReferences")
public interface FileReferenceFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/files/references/claim")
    ServerResponseEntity<List<FileReferenceVO>> claim(@RequestBody FileReferenceRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/files/references/release")
    ServerResponseEntity<Void> release(@RequestBody FileReferenceRequest request);

    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/files/references/access")
    ServerResponseEntity<String> signedRead(@RequestBody FileReferenceAccessRequest request);
}
