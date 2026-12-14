package com.mall4j.cloud.order.controller.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.service.TestPickupService;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/a/aftersales/{aftersaleId}")
public class TestPickupController {
    private final TestPickupService service;
    public TestPickupController(TestPickupService service) { this.service=service; }
    @GetMapping("/pickup-slots") public ServerResponseEntity<List<Map<String,Object>>> slots(@PathVariable("aftersaleId") String aftersaleId) { return ServerResponseEntity.success(service.slots(aftersaleId)); }
    @GetMapping("/pickup") public ServerResponseEntity<Map<String,Object>> current(@PathVariable("aftersaleId") String aftersaleId) { return ServerResponseEntity.success(service.current(aftersaleId)); }
    @PostMapping("/pickup") public ServerResponseEntity<Map<String,Object>> book(@PathVariable("aftersaleId") String aftersaleId,@RequestBody JsonNode input,@RequestHeader(value="Idempotency-Key",required=false) String key) {
        return ServerResponseEntity.success(service.book(aftersaleId,input,key));
    }
}
