package com.mall4j.cloud.api.auth.feign;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@FeignClient(value="mall4cloud-auth",contextId="consumerWechatBinding")
public interface WechatBindingFeignClient {
    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/wechat/binding") ServerResponseEntity<Map<String,Object>> binding(@RequestParam("userId") long userId);
}
