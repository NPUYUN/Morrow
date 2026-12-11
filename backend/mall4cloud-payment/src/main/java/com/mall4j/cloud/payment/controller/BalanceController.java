package com.mall4j.cloud.payment.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.service.checkout.BalanceService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import static com.mall4j.cloud.common.util.BusinessInput.id;

@RestController
public class BalanceController {
    private final BalanceService service;
    public BalanceController(BalanceService service){this.service=service;}
    @GetMapping("/a/balance") public ServerResponseEntity<Map<String,Object>> account(){return ServerResponseEntity.success(service.account(BusinessAccess.consumer()));}
    @GetMapping("/a/balance/ledger") public ServerResponseEntity<Map<String,Object>> ledger(@RequestParam(value="pageNum",defaultValue="1") int page,@RequestParam(value="pageSize",defaultValue="20") int size){return ServerResponseEntity.success(service.ledger(BusinessAccess.consumer(),page,size));}
    @GetMapping("/p/balance/accounts/{userId}") public ServerResponseEntity<Map<String,Object>> platformAccount(@PathVariable("userId") String user){return ServerResponseEntity.success(service.platformAccount(id(user)));}
    @PostMapping("/p/balance/test-credits") public ServerResponseEntity<Map<String,Object>> credit(@RequestBody JsonNode body,@RequestHeader("Idempotency-Key") String key){return ServerResponseEntity.success(service.credit(body,key));}
}
