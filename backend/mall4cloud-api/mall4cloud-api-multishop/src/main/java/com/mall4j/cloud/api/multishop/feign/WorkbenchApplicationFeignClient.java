package com.mall4j.cloud.api.multishop.feign;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@FeignClient(value="mall4cloud-multishop",contextId="workbenchApplications") public interface WorkbenchApplicationFeignClient {
 @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/workbench/applications") ServerResponseEntity<Map<String,Object>> facts();
}
