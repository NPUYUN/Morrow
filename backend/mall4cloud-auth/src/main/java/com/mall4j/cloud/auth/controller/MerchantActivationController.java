package com.mall4j.cloud.auth.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.auth.dto.MerchantProvisionRequest;
import com.mall4j.cloud.api.auth.feign.MerchantProvisionFeignClient;
import com.mall4j.cloud.auth.service.MerchantActivationService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController public class MerchantActivationController implements MerchantProvisionFeignClient {
 private final MerchantActivationService service;public MerchantActivationController(MerchantActivationService service){this.service=service;}
 @Override public ServerResponseEntity<Boolean> provision(MerchantProvisionRequest request){return ServerResponseEntity.success(service.provision(request));}
 @PostMapping("/a/merchant-activation") public ServerResponseEntity<Map<String,Object>> activate(@RequestBody JsonNode body,@RequestHeader("Idempotency-Key") String key){return ServerResponseEntity.success(service.activate(body,key));}
}
