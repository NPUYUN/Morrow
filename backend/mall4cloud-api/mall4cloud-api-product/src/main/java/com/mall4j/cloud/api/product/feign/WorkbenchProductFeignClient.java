package com.mall4j.cloud.api.product.feign;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@FeignClient(value="mall4cloud-product",contextId="workbenchProducts") public interface WorkbenchProductFeignClient {
 @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/workbench/products") ServerResponseEntity<Map<String,Long>> facts(@RequestParam("shopId") long shop);
}
