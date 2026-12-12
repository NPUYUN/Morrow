package com.mall4j.cloud.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.auth.dto.PaymentAuthorizationRequest;
import com.mall4j.cloud.api.auth.feign.PaymentCredentialFeignClient;
import com.mall4j.cloud.auth.service.PaymentCredentialService;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.auth.manager.TokenStore;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
public class ConsumerSecurityController implements PaymentCredentialFeignClient {
    @org.springframework.beans.factory.annotation.Autowired private com.mall4j.cloud.auth.service.ConsumerPhoneService phoneService;
    private final PaymentCredentialService service;private final AuthAccountMapper accounts;private final TokenStore tokens;
    public ConsumerSecurityController(PaymentCredentialService service,AuthAccountMapper accounts,TokenStore tokens) { this.service=service;this.accounts=accounts;this.tokens=tokens; }
    @GetMapping("/a/security") public ServerResponseEntity<Map<String,Object>> security() {
        var identity=BusinessAccess.identity(0);var account=accounts.getByUserIdAndType(identity.getUserId(),0);
        if(account==null || !Integer.valueOf(1).equals(account.getStatus())) throw ApiV1Exception.rejected("FORBIDDEN");
        String phone=account.getUsername();return ServerResponseEntity.success(Map.of("maskedPhone",(phone!=null && phone.matches("1[0-9]{10}")?phone.substring(0,3)+"****"+phone.substring(7):"已绑定账号"),"paymentPasswordSet",service.configured(identity.getUserId()),"paymentPasswordVersion",service.credentialVersion(identity.getUserId()),"sessions",tokens.activeSessions(identity),"version",phoneService.version(identity.getUserId())));
    }
    @PutMapping("/a/phone") public ServerResponseEntity<Map<String,Object>> phone(@RequestBody JsonNode input){return ServerResponseEntity.success(phoneService.change(input));}
    @PutMapping("/a/payment-password") public ServerResponseEntity<Void> set(@RequestBody JsonNode body) { service.setPassword(body);return ServerResponseEntity.success(); }
    @Override public ServerResponseEntity<String> authorize(PaymentAuthorizationRequest request) { return ServerResponseEntity.success(service.authorize(request)); }
    @Override public ServerResponseEntity<Boolean> consume(PaymentAuthorizationRequest request) { return ServerResponseEntity.success(service.consume(request)); }
    @Override public ServerResponseEntity<Boolean> configured(long userId) { return ServerResponseEntity.success(service.configured(userId)); }
}
