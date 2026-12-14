package com.mall4j.cloud.platform.controller;

import com.mall4j.cloud.common.database.vo.PageVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.platform.service.SiteSettingsService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/p/config")
public class SiteSettingsController {
    private final SiteSettingsService settings;
    public SiteSettingsController(SiteSettingsService settings) { this.settings = settings; }
    @GetMapping("/page")
    public ServerResponseEntity<PageVO<SiteSettingsService.View>> page(
            @RequestParam(defaultValue = "1") int pageNum, @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String keyword, @RequestParam(required = false) String key) {
        return ServerResponseEntity.success(settings.page(pageNum, pageSize, keyword == null ? key : keyword));
    }
    @GetMapping
    public ServerResponseEntity<SiteSettingsService.View> get(@RequestParam String key) {
        return ServerResponseEntity.success(settings.get(key));
    }
}
