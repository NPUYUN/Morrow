package com.mall4j.cloud.product.controller;
import com.mall4j.cloud.api.product.dto.CommercialPriceRequest;
import com.mall4j.cloud.api.product.vo.CommercialPrice;
import com.mall4j.cloud.api.product.feign.CommercialPricingFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.product.service.CommercialPricingService;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.id;
@RestController public class CommercialPricingController implements CommercialPricingFeignClient {
 private final CommercialPricingService service;public CommercialPricingController(CommercialPricingService service){this.service=service;}
 @Override public ServerResponseEntity<CommercialPrice> price(CommercialPriceRequest request){return ServerResponseEntity.success(service.price(request));}
 @GetMapping("/a/sku-prices") public ServerResponseEntity<List<CommercialPrice>> mine(@RequestParam("skuIds") String ids){long user=BusinessAccess.consumer();var parsed=Arrays.stream(ids.split(",")).distinct().toList();if(parsed.isEmpty() || parsed.size()>100)throw ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(parsed.stream().map(sku->service.price(new CommercialPriceRequest(user,id(sku),1,List.of()))).toList());}
}
