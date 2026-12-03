package com.mall4j.cloud.api.rbac.feign;

import com.mall4j.cloud.api.rbac.dto.AdminRoleSafetyRequest;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(value = "mall4cloud-rbac", contextId = "adminRoleSafety")
public interface AdminRoleSafetyFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/adminSafety/isLastEnabledAdmin")
    ServerResponseEntity<Boolean> isLastEnabledAdmin(@RequestBody AdminRoleSafetyRequest request);
}
