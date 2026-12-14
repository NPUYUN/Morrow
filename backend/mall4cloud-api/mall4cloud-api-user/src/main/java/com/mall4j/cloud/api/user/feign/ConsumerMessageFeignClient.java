package com.mall4j.cloud.api.user.feign;

import com.mall4j.cloud.api.user.dto.ConsumerMessageEvent;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(value = "mall4cloud-user", contextId = "consumerMessages")
public interface ConsumerMessageFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/consumer-messages/events")
    ServerResponseEntity<String> accept(@RequestBody ConsumerMessageEvent event);
}
