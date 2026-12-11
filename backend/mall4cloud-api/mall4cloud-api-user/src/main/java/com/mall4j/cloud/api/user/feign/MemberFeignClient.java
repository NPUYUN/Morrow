package com.mall4j.cloud.api.user.feign;

import com.mall4j.cloud.api.user.vo.MemberIdentity;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(value="mall4cloud-user",contextId="memberIdentity")
public interface MemberFeignClient {
    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/members/active-level-ids")
    ServerResponseEntity<java.util.List<String>> activeLevelIds();
    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/members/identity")
    ServerResponseEntity<MemberIdentity> identity(@RequestParam("userId") long userId);
}
