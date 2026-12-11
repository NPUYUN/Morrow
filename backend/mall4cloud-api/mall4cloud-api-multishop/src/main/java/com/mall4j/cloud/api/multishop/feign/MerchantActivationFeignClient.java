package com.mall4j.cloud.api.multishop.feign;
import com.mall4j.cloud.api.multishop.vo.MerchantActivationContext;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
@FeignClient(value="mall4cloud-multishop",contextId="merchantActivation")
public interface MerchantActivationFeignClient {
 @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/merchant/activation-context") ServerResponseEntity<MerchantActivationContext> context(@RequestParam("applicantUserId") long user,@RequestParam("shopId") long shop);
 @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/merchant/activate-shop") ServerResponseEntity<Boolean> activate(@RequestBody MerchantActivationContext context);
}
