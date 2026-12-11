package com.mall4j.cloud.api.user.feign;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@FeignClient(value="mall4cloud-payment",contextId="BalanceMemberSummary")
public interface BalanceMemberSummaryFeignClient {
 @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/member-summary")
 ServerResponseEntity<Map<String,Long>> summary(@RequestParam("userId") long userId);
}
