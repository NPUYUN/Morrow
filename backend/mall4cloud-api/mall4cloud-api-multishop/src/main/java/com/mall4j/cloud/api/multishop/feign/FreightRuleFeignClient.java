package com.mall4j.cloud.api.multishop.feign;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import java.util.Map;
@FeignClient(value="mall4cloud-multishop", contextId="freightRule")
public interface FreightRuleFeignClient {
    @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX + "/insider/freight/rule")
    ServerResponseEntity<Map<String,Object>> rule(@RequestParam("shopId") Long shopId);
}
