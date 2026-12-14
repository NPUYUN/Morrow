package com.mall4j.cloud.rbac.feign;

import com.mall4j.cloud.api.rbac.dto.AdminRoleSafetyRequest;
import com.mall4j.cloud.api.rbac.feign.AdminRoleSafetyFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.rbac.service.AdminRoleSafetyService;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AdminRoleSafetyFeignController implements AdminRoleSafetyFeignClient {
    private final AdminRoleSafetyService service;

    public AdminRoleSafetyFeignController(AdminRoleSafetyService service) {
        this.service = service;
    }

    @Override
    public ServerResponseEntity<Boolean> isLastEnabledAdmin(AdminRoleSafetyRequest request) {
        if (request == null) throw ApiV1Exception.rejected("VALIDATION_FAILED");
        return ServerResponseEntity.success(service.isLastEnabledAdmin(
                request.getUserId(), request.getSysType(), request.getTenantId()));
    }
}
