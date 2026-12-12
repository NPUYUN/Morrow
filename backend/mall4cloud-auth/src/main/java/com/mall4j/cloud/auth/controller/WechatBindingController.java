package com.mall4j.cloud.auth.controller;
import com.mall4j.cloud.api.auth.feign.WechatBindingFeignClient;
import com.mall4j.cloud.auth.service.WechatIdentityService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;
@RestController
public class WechatBindingController implements WechatBindingFeignClient {
    private final WechatIdentityService service;public WechatBindingController(WechatIdentityService service){this.service=service;}
    @Override public ServerResponseEntity<Map<String,Object>> binding(long userId){if(userId<1)throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(service.binding(userId));}
}
