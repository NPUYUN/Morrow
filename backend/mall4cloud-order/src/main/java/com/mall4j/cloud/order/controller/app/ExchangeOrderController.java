package com.mall4j.cloud.order.controller.app;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.order.service.ExchangeOrderService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import static com.mall4j.cloud.common.util.BusinessInput.id;
@RestController @RequestMapping("/a/exchange-orders") public class ExchangeOrderController {
 private final ExchangeOrderService service;public ExchangeOrderController(ExchangeOrderService service){this.service=service;}
 @PostMapping public ServerResponseEntity<Map<String,Object>> create(@RequestBody JsonNode body,@RequestHeader("Idempotency-Key") String key){return ServerResponseEntity.success(service.create(body,key));}
 @GetMapping("/page") public ServerResponseEntity<Map<String,Object>> page(@RequestParam(value="pageNum",defaultValue="1") int page,@RequestParam(value="pageSize",defaultValue="20") int size){return ServerResponseEntity.success(service.page(page,size));}
 @GetMapping("/{exchangeOrderId}") public ServerResponseEntity<Map<String,Object>> detail(@PathVariable("exchangeOrderId") String order){return ServerResponseEntity.success(service.detail(id(order)));}
 @PostMapping("/{exchangeOrderId}/cancel") public ServerResponseEntity<Map<String,Object>> cancel(@PathVariable("exchangeOrderId") String order,@RequestBody JsonNode body,@RequestHeader("Idempotency-Key") String key){return ServerResponseEntity.success(service.cancel(id(order),body,key));}
}
