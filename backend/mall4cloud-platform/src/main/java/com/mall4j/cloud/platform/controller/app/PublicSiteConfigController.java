package com.mall4j.cloud.platform.controller.app;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.platform.service.PublicSiteConfigService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** COMMON-001/002 expose published content only, never arbitrary sys_config keys. */
@RestController
@RequestMapping("/ua")
public class PublicSiteConfigController {
    private final PublicSiteConfigService sites;
    public PublicSiteConfigController(PublicSiteConfigService sites) { this.sites = sites; }
    @GetMapping("/site-config")
    public ServerResponseEntity<PublicSiteConfigService.SiteConfig> siteConfig() {
        return ServerResponseEntity.success(sites.siteConfig());
    }
    @GetMapping("/documents/{type}")
    public ServerResponseEntity<PublicSiteConfigService.LegalDocument> document(@PathVariable String type) {
        return ServerResponseEntity.success(sites.document(type));
    }
}
