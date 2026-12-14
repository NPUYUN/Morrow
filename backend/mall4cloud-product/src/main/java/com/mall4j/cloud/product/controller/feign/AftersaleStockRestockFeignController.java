package com.mall4j.cloud.product.controller.feign;

import com.mall4j.cloud.api.product.dto.AftersaleStockRestockDTO;
import com.mall4j.cloud.common.feign.FeignInsideAuthConfig;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.AftersaleStockRestockService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController @RequestMapping(FeignInsideAuthConfig.FEIGN_INSIDE_URL_PREFIX+"/insider/inventory")
public class AftersaleStockRestockFeignController {
    private final AftersaleStockRestockService service;
    public AftersaleStockRestockFeignController(AftersaleStockRestockService service){this.service=service;}
    @PostMapping("/aftersale-restock")
    public ServerResponseEntity<Boolean> restock(@RequestBody AftersaleStockRestockDTO request){return ServerResponseEntity.success(service.restock(request));}
}
