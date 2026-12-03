package com.mall4j.cloud.api.order.feign;

import com.mall4j.cloud.api.order.dto.AftersaleFileContextRequest;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** Protected order-side authorization for merchant inspection-file upload and claim. */
@FeignClient(value = "mall4cloud-order", contextId = "aftersaleFileContext")
public interface AftersaleFileContextFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/aftersales/file-context/authorize")
    ServerResponseEntity<Boolean> authorize(@RequestBody AftersaleFileContextRequest request);
}
