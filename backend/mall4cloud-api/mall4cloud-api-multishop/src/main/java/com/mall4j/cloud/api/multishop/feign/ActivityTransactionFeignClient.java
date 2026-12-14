package com.mall4j.cloud.api.multishop.feign;
import com.mall4j.cloud.api.multishop.dto.*;
import com.mall4j.cloud.api.multishop.vo.ActivityOffer;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
import java.util.*;
@FeignClient(value="mall4cloud-multishop",contextId="activityTransaction")
public interface ActivityTransactionFeignClient {
 @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/activity/preview") ServerResponseEntity<List<ActivityOffer>> preview(@RequestBody ActivityPreviewRequest request);
 @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/activity/reserve") ServerResponseEntity<Map<String,Object>> reserve(@RequestBody ActivityReservationRequest request);
 @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/activity/consume") ServerResponseEntity<Map<String,Object>> consume(@RequestBody ActivitySettlementRequest request);
 @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/activity/release") ServerResponseEntity<Map<String,Object>> release(@RequestBody ActivitySettlementRequest request);
}
