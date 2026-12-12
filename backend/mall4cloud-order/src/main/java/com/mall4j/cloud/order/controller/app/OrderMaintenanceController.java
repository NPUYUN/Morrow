package com.mall4j.cloud.order.controller.app;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.service.OrderMaintenanceService;
import com.mall4j.cloud.order.vo.OrderShopVO;
import org.springframework.web.bind.annotation.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;
@RestController
public class OrderMaintenanceController {
    private final OrderMaintenanceService service;
    public OrderMaintenanceController(OrderMaintenanceService service){this.service=service;}
    @PutMapping("/a/orders/{orderId}/address") public ServerResponseEntity<OrderShopVO> address(@PathVariable String orderId,@RequestBody JsonNode input){return ServerResponseEntity.success(service.address(id(orderId),input));}
}
