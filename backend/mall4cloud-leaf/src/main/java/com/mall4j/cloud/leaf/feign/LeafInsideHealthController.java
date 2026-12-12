package com.mall4j.cloud.leaf.feign;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/** Protected by LeafInsideAuthInterceptor; exposes the database probe without dependency details. */
@RestController
public class LeafInsideHealthController {
    private final LeafHealthController database;
    private final String service;

    public LeafInsideHealthController(LeafHealthController database, @Value("${spring.application.name}") String service) {
        this.database = database;
        this.service = service;
    }

    @GetMapping("/feign/insider/health")
    public ServerResponseEntity<Map<String, Object>> health() {
        return ServerResponseEntity.success(Map.of("service", service,
                "status", database.databaseStatus(), "checkedAt", Instant.now().toString()));
    }
}
