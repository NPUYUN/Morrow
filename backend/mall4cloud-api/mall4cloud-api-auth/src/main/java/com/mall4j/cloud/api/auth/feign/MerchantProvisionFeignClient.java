package com.mall4j.cloud.api.auth.feign;
import com.mall4j.cloud.api.auth.dto.MerchantProvisionRequest;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
@FeignClient(value="mall4cloud-auth",contextId="merchantProvision")
public interface MerchantProvisionFeignClient {
 @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/merchant/provision") ServerResponseEntity<Boolean> provision(@RequestBody MerchantProvisionRequest request);
}
