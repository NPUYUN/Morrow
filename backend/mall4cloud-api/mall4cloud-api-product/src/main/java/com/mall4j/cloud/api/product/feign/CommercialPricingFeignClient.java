package com.mall4j.cloud.api.product.feign;
import com.mall4j.cloud.api.product.dto.CommercialPriceRequest;
import com.mall4j.cloud.api.product.vo.CommercialPrice;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;
@FeignClient(value="mall4cloud-product",contextId="commercialPricing")
public interface CommercialPricingFeignClient {
 @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/commercial-pricing") ServerResponseEntity<CommercialPrice> price(@RequestBody CommercialPriceRequest request);
}
