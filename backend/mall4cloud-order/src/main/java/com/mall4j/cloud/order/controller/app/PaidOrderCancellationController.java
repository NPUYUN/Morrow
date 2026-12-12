package com.mall4j.cloud.order.controller.app;

import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.dto.app.CancelOrderRequest;
import com.mall4j.cloud.order.service.PaidOrderCancellationService;
import com.mall4j.cloud.order.vo.app.CancelOrderResultVO;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/a/orders")
public class PaidOrderCancellationController {
    private final PaidOrderCancellationService service;
    public PaidOrderCancellationController(PaidOrderCancellationService service) { this.service=service; }
    @PostMapping("/{orderId}/cancel-paid")
    public ServerResponseEntity<CancelOrderResultVO> cancel(@PathVariable("orderId") String orderId,
            @RequestBody CancelOrderRequest request,
            @RequestHeader(value="Idempotency-Key",required=false) String key) {
        if(!orderId.matches("[1-9][0-9]{0,18}")) throw com.mall4j.cloud.common.util.BusinessInput.field("orderId","订单ID无效");
        long parsed;
        try { parsed=Long.parseLong(orderId); }
        catch(NumberFormatException ex) { throw com.mall4j.cloud.common.util.BusinessInput.field("orderId","订单ID无效"); }
        return ServerResponseEntity.success(service.cancel(parsed,request,key));
    }
}
