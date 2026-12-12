package com.mall4j.cloud.order.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.service.OrderInvoiceService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import static com.mall4j.cloud.common.util.BusinessInput.*;
@RestController
public class OrderInvoiceController {
    private final OrderInvoiceService service;public OrderInvoiceController(OrderInvoiceService service){this.service=service;}
    @GetMapping("/a/orders/{orderId}/invoice") public ServerResponseEntity<Map<String,Object>> read(@PathVariable String orderId){return ServerResponseEntity.success(service.read(id(orderId)));}
    @GetMapping("/m/orders/{orderId}/invoice") public ServerResponseEntity<Map<String,Object>> merchant(@PathVariable String orderId){return ServerResponseEntity.success(service.merchant(id(orderId)));}
    @PostMapping("/m/orders/{orderId}/invoice") public ServerResponseEntity<Map<String,Object>> process(@PathVariable String orderId,@RequestBody JsonNode input){return ServerResponseEntity.success(service.process(id(orderId),input));}
    @GetMapping("/{role:a|m}/orders/{orderId}/invoice/document") public ServerResponseEntity<Map<String,Object>> document(@PathVariable String role,@PathVariable String orderId){return ServerResponseEntity.success(service.document(id(orderId),"m".equals(role)));}
}
