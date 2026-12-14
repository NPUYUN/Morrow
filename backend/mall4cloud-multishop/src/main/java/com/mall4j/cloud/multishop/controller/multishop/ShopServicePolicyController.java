package com.mall4j.cloud.multishop.controller.multishop;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.ShopServicePolicyService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/m/service-policy")
public class ShopServicePolicyController {
    private final ShopServicePolicyService service;
    public ShopServicePolicyController(ShopServicePolicyService service) { this.service=service; }
    @GetMapping public ServerResponseEntity<Map<String,Object>> read() { return ServerResponseEntity.success(service.read()); }
    @PutMapping public ServerResponseEntity<Map<String,Object>> save(@RequestBody JsonNode body) { return ServerResponseEntity.success(service.save(body)); }
}
