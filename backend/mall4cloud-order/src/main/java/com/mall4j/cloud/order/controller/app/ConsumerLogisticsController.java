package com.mall4j.cloud.order.controller.app;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.service.ConsumerLogisticsService;
import com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/a/orders")
public class ConsumerLogisticsController {
    private final ConsumerLogisticsService service;
    public ConsumerLogisticsController(ConsumerLogisticsService service) { this.service = service; }

    @GetMapping("/{orderId}/logistics")
    @Operation(summary = "查询本人订单的发货记录与物流状态")
    public ServerResponseEntity<ConsumerLogisticsVO> logistics(@PathVariable("orderId") String orderId) {
        return ServerResponseEntity.success(service.logistics(AuthUserContext.get(), orderId));
    }
}
