package com.mall4j.cloud.api.multishop.feign;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Map;

/** Reads the consumer-facing shop promises for the purchase-time return policy. */
@FeignClient(value = "mall4cloud-multishop", contextId = "shopHeadInfo")
public interface ShopHeadInfoFeignClient {
    @GetMapping("/ua/shop_detail/head_info")
    ServerResponseEntity<Map<String, Object>> getShopHeadInfo(@RequestParam("shopId") String shopId,
                                                            @RequestParam("spuId") String spuId);
}
