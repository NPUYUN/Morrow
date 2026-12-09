package com.mall4j.cloud.platform.controller;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.platform.service.SiteSettingsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;


/**
 * @author chenlin
 * @DateTime: 2020/3/19 8:29
 * @description: 支付配置、文件上传配置、短信配置、快递配置、小程序配置、公众号配置
 */
@RestController
@RequestMapping("/sys_config")
public class SysConfigController {


    @Autowired
    private SiteSettingsService settings;

    /**
     * 获取保存支付宝支付配置信息
     */
    @GetMapping("/info/{key}")
    public ServerResponseEntity<String> info(@PathVariable("key")String key){
        return ServerResponseEntity.success(settings.get(key).value());
    }

    /**
     * 保存配置
     */
    @PostMapping("/save")
    public ServerResponseEntity<SiteSettingsService.View> save(@RequestBody SiteSettingsService.Input sysConfig){
        settings.save(sysConfig);
        return ServerResponseEntity.success(settings.get(sysConfig.key()));
    }




}
