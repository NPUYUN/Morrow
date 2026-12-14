package com.mall4j.cloud.api.product.feign;
import com.mall4j.cloud.api.product.dto.*;
import com.mall4j.cloud.api.product.vo.ExchangeProductView;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@FeignClient(value="mall4cloud-product",contextId="pointExchange")
public interface ExchangeFeignClient {
 @GetMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/exchanges/product") ServerResponseEntity<ExchangeProductView> product(@RequestParam("exchangeProductId") long product);
 @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/exchanges/reserve") ServerResponseEntity<Map<String,Object>> reserve(@RequestBody ExchangeReserveRequest request);
 @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/exchanges/consume") ServerResponseEntity<Map<String,Object>> consume(@RequestBody ExchangeSettlementRequest request);
 @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/exchanges/release") ServerResponseEntity<Map<String,Object>> release(@RequestBody ExchangeSettlementRequest request);
}
