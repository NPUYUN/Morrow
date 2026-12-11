package com.mall4j.cloud.api.auth.feign;

import com.mall4j.cloud.api.auth.dto.PaymentAuthorizationRequest;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

@FeignClient(value="mall4cloud-auth",contextId="paymentCredential")
public interface PaymentCredentialFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/payment-credential/authorize")
    ServerResponseEntity<String> authorize(@RequestBody PaymentAuthorizationRequest request);
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/payment-credential/consume")
    ServerResponseEntity<Boolean> consume(@RequestBody PaymentAuthorizationRequest request);
    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/payment-credential/configured")
    ServerResponseEntity<Boolean> configured(@RequestParam("userId") long userId);
}
