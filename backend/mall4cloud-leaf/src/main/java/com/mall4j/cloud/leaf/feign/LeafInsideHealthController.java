package com.mall4j.cloud.leaf.feign;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/** Protected by LeafInsideAuthInterceptor; exposes the aggregate status without datasource details. */
@RestController
public class LeafInsideHealthController {
    private final HealthEndpoint health;
    private final String service;

    public LeafInsideHealthController(HealthEndpoint health, @Value("${spring.application.name}") String service) {
        this.health = health;
        this.service = service;
    }

    @GetMapping("/feign/insider/health")
    public ServerResponseEntity<Map<String, Object>> health() {
        return ServerResponseEntity.success(Map.of("service", service,
                "status", health.health().getStatus().getCode(), "checkedAt", Instant.now().toString()));
    }
}
