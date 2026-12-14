package com.mall4j.cloud.multishop.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.ShopSettingsService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import static com.mall4j.cloud.common.util.BusinessInput.id;
@RestController public class ShopBusinessStatusController {
 private final ShopSettingsService service;public ShopBusinessStatusController(ShopSettingsService service){this.service=service;}
 @PostMapping("/platform/shops/{shopId}/business-status") public ServerResponseEntity<Map<String,Object>> status(@PathVariable("shopId") String shop,@RequestBody JsonNode body,@RequestHeader("Idempotency-Key") String key){return ServerResponseEntity.success(service.status(id(shop),body,key));}
}
