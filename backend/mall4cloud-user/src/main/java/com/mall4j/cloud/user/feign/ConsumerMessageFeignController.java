package com.mall4j.cloud.user.feign;

import com.mall4j.cloud.api.user.dto.ConsumerMessageEvent;
import com.mall4j.cloud.api.user.feign.ConsumerMessageFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.user.service.ConsumerMessageService;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ConsumerMessageFeignController implements ConsumerMessageFeignClient {
    private final ConsumerMessageService service;
    public ConsumerMessageFeignController(ConsumerMessageService service) { this.service = service; }
    @Override public ServerResponseEntity<String> accept(ConsumerMessageEvent event) {
        return ServerResponseEntity.success(service.acceptOrderEvent(event));
    }
}
