package com.mall4j.cloud.product.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.product.dto.*;
import com.mall4j.cloud.api.product.vo.ExchangeProductView;
import com.mall4j.cloud.api.product.feign.ExchangeFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.product.service.ExchangeProductService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import static com.mall4j.cloud.common.util.BusinessInput.id;
@RestController public class ExchangeProductController implements ExchangeFeignClient {
 private final ExchangeProductService service;public ExchangeProductController(ExchangeProductService service){this.service=service;}
 @GetMapping("/ua/exchanges/page") public ServerResponseEntity<Map<String,Object>> page(@RequestParam(value="pageNum",defaultValue="1") int page,@RequestParam(value="pageSize",defaultValue="20") int size){return ServerResponseEntity.success(service.page(false,page,size,null,null));}
 @GetMapping("/p/exchanges/page") public ServerResponseEntity<Map<String,Object>> platformPage(@RequestParam(value="pageNum",defaultValue="1") int page,@RequestParam(value="pageSize",defaultValue="20") int size,@RequestParam(value="keyword",required=false) String keyword,@RequestParam(value="status",required=false) Integer status){return ServerResponseEntity.success(service.page(true,page,size,keyword,status));}
 @GetMapping("/p/exchanges") public ServerResponseEntity<ExchangeProductView> detail(@RequestParam("exchangeProductId") String product){return ServerResponseEntity.success(service.detail(id(product),true));}
 @PostMapping("/p/exchanges") public ServerResponseEntity<ExchangeProductView> create(@RequestBody JsonNode body){return ServerResponseEntity.success(service.save(body,false));}
 @PutMapping("/p/exchanges") public ServerResponseEntity<ExchangeProductView> update(@RequestBody JsonNode body){return ServerResponseEntity.success(service.save(body,true));}
 @DeleteMapping("/p/exchanges") public ServerResponseEntity<Void> delete(@RequestParam("exchangeProductId") String product,@RequestParam("version") int version){service.delete(id(product),version);return ServerResponseEntity.success();}
 @Override public ServerResponseEntity<ExchangeProductView> product(long product){return ServerResponseEntity.success(service.detail(product,false));}
 @Override public ServerResponseEntity<Map<String,Object>> reserve(ExchangeReserveRequest request){return ServerResponseEntity.success(service.reserve(request));}
 @Override public ServerResponseEntity<Map<String,Object>> consume(ExchangeSettlementRequest request){return ServerResponseEntity.success(service.settle(request,true));}
 @Override public ServerResponseEntity<Map<String,Object>> release(ExchangeSettlementRequest request){return ServerResponseEntity.success(service.settle(request,false));}
}
