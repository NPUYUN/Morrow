package com.mall4j.cloud.platform.feign;

import com.mall4j.cloud.api.platform.feign.ConfigFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.platform.service.SysConfigService;
import com.mall4j.cloud.platform.service.PublicSiteConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RestController;

/**
 * @author FrozenWatermelon
 * @date 2020/12/30
 */
@RestController
public class ConfigFeignController implements ConfigFeignClient {

    @Autowired
    private SysConfigService sysConfigService;

    @Autowired
    private PublicSiteConfigService publicSiteConfigService;

    @Override
    public ServerResponseEntity<String> getConfig(String key) {
        if ("site.agreementVersion".equals(key)) {
            return ServerResponseEntity.success(publicSiteConfigService.registrationAgreementVersion());
        }
        return ServerResponseEntity.success(sysConfigService.getValue(key));
    }
}
