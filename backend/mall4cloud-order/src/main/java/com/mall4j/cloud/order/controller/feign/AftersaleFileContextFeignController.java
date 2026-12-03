package com.mall4j.cloud.order.controller.feign;

import com.mall4j.cloud.api.order.dto.AftersaleFileContextRequest;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.service.MerchantAftersaleService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Internal-only context check used by the file service for merchant inspection evidence. */
@RestController
@RequestMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/aftersales/file-context")
public class AftersaleFileContextFeignController {
    private final MerchantAftersaleService service;

    public AftersaleFileContextFeignController(MerchantAftersaleService service) { this.service = service; }

    @PostMapping("/authorize")
    public ServerResponseEntity<Boolean> authorize(@RequestBody AftersaleFileContextRequest request) {
        return ServerResponseEntity.success(service.authorizeInspectionFileContext(request));
    }
}
