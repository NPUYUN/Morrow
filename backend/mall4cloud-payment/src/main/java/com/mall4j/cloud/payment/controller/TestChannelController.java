package com.mall4j.cloud.payment.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.service.checkout.PersistentTestChannelService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/a/payment")
public class TestChannelController {
    private final PersistentTestChannelService test;
    public TestChannelController(PersistentTestChannelService test){this.test=test;}
    @GetMapping("/attempts/{attemptId}/test-result") public ServerResponseEntity<Map<String,Object>> payment(@PathVariable("attemptId") String id){return ServerResponseEntity.success(test.paymentState(BusinessAccess.consumer(),id));}
    @PostMapping("/attempts/{attemptId}/test-result") public ServerResponseEntity<Map<String,Object>> payment(@PathVariable("attemptId") String id,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){return ServerResponseEntity.success(test.paymentControl(BusinessAccess.consumer(),id,body,key));}
    @GetMapping("/test-refunds/{refundId}") public ServerResponseEntity<Map<String,Object>> refund(@PathVariable("refundId") String id){return ServerResponseEntity.success(test.refundState(BusinessAccess.consumer(),id));}
    @PostMapping("/test-refunds/{refundId}") public ServerResponseEntity<Map<String,Object>> refund(@PathVariable("refundId") String id,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){return ServerResponseEntity.success(test.refundControl(BusinessAccess.consumer(),id,body,key));}
}
