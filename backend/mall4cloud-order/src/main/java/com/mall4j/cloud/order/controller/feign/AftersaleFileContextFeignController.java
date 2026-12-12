package com.mall4j.cloud.order.controller.feign;

import com.mall4j.cloud.api.order.dto.AftersaleFileContextRequest;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.service.MerchantAftersaleService;
import com.mall4j.cloud.order.service.PlatformAftersaleService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Internal-only context check used by the file service for merchant inspection evidence. */
@RestController
@RequestMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/aftersales/file-context")
public class AftersaleFileContextFeignController {
    private final MerchantAftersaleService service;
    private final PlatformAftersaleService platform;

    public AftersaleFileContextFeignController(MerchantAftersaleService service,PlatformAftersaleService platform) {
        this.service = service;this.platform=platform;
    }

    @PostMapping("/authorize")
    public ServerResponseEntity<Boolean> authorize(@RequestBody AftersaleFileContextRequest request) {
        if(request!=null&&Integer.valueOf(2).equals(request.getOperatorSysType()))
            return ServerResponseEntity.success(platform.authorizeInspectionRead(request));
        return ServerResponseEntity.success(service.authorizeInspectionFileContext(request));
    }
}
