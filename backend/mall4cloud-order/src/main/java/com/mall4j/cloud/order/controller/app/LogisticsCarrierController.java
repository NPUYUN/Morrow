package com.mall4j.cloud.order.controller.app;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.service.MerchantOrderQueryService;
import com.mall4j.cloud.order.vo.merchant.CarrierVO;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.List;

@RestController
@RequestMapping("/ua/logistics")
public class LogisticsCarrierController {
    private final MerchantOrderQueryService orderQueryService;

    public LogisticsCarrierController(MerchantOrderQueryService orderQueryService) {
        this.orderQueryService = orderQueryService;
    }

    @GetMapping("/carriers")
    @Operation(summary = "查询当前启用的承运商字典")
    public ServerResponseEntity<List<CarrierVO>> carriers() {
        return ServerResponseEntity.success(orderQueryService.carriers(AuthUserContext.get()));
    }
}
