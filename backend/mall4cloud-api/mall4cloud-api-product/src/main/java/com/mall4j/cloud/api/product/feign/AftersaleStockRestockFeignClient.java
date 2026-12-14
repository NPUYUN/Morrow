package com.mall4j.cloud.api.product.feign;

import com.mall4j.cloud.api.product.dto.AftersaleStockRestockDTO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

@FeignClient(value="mall4cloud-product",contextId="aftersaleStockRestock")
public interface AftersaleStockRestockFeignClient {
    @PostMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/inventory/aftersale-restock")
    ServerResponseEntity<Boolean> restock(@RequestBody AftersaleStockRestockDTO request);
}
