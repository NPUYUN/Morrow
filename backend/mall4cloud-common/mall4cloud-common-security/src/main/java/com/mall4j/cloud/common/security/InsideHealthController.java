package com.mall4j.cloud.common.security;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.web.bind.annotation.*;
import java.time.Instant;
import java.util.Map;
/** AuthFilter verifies the insider secret and socket peer before this route. No dependency details escape. */
@RestController public class InsideHealthController {
 private final ObjectProvider<HealthEndpoint> health;private final String service;
 public InsideHealthController(ObjectProvider<HealthEndpoint> health,@Value("${spring.application.name}") String service){this.health=health;this.service=service;}
 @GetMapping("/feign/insider/health") public ServerResponseEntity<Map<String,Object>> health(){var endpoint=health.getIfAvailable();String status=endpoint==null?"UNKNOWN":endpoint.health().getStatus().getCode();return ServerResponseEntity.success(Map.of("service",service,"status",status,"checkedAt",Instant.now().toString()));}
}
