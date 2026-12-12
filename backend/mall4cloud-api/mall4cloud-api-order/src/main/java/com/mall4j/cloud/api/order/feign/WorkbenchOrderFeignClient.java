package com.mall4j.cloud.api.order.feign;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@FeignClient(value="mall4cloud-order",contextId="workbenchOrders") public interface WorkbenchOrderFeignClient {
 @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/workbench/orders") ServerResponseEntity<Map<String,Object>> facts(@RequestParam("shopId") long shop);
}
