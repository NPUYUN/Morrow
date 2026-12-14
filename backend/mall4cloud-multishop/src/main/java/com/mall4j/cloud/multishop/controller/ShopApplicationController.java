package com.mall4j.cloud.multishop.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.multishop.feign.MerchantActivationFeignClient;
import com.mall4j.cloud.api.multishop.vo.MerchantActivationContext;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.ShopApplicationService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import static com.mall4j.cloud.common.util.BusinessInput.id;
@RestController public class ShopApplicationController implements MerchantActivationFeignClient {
 private final ShopApplicationService service;public ShopApplicationController(ShopApplicationService service){this.service=service;}
 @GetMapping("/a/shop-application") public ServerResponseEntity<Map<String,Object>> mine(){return ServerResponseEntity.success(service.mine());}
 @PutMapping("/a/shop-application/draft") public ServerResponseEntity<Map<String,Object>> draft(@RequestBody JsonNode body){return ServerResponseEntity.success(service.save(body,false,null));}
 @PostMapping("/a/shop-application/submit") public ServerResponseEntity<Map<String,Object>> submit(@RequestBody JsonNode body,@RequestHeader("Idempotency-Key") String key){return ServerResponseEntity.success(service.save(body,true,key));}
 @GetMapping("/p/shop_applications/page") public ServerResponseEntity<Map<String,Object>> page(@RequestParam(value="pageNum",defaultValue="1") int page,@RequestParam(value="pageSize",defaultValue="20") int size,@RequestParam(value="status",required=false) String status,@RequestParam(value="keyword",required=false) String keyword){return ServerResponseEntity.success(service.page(page,size,status,keyword));}
 @GetMapping("/p/shop_applications/{applicationId}") public ServerResponseEntity<Map<String,Object>> detail(@PathVariable("applicationId") String application){return ServerResponseEntity.success(service.detail(id(application)));}
 @GetMapping("/p/shop_applications/{applicationId}/qualifications/{fileId}") public ServerResponseEntity<Map<String,Object>> qualification(@PathVariable("applicationId") String application,@PathVariable("fileId") String file){return ServerResponseEntity.success(service.qualification(id(application),id(file)));}
 @PostMapping("/p/shop_applications/{applicationId}/review") public ServerResponseEntity<Map<String,Object>> review(@PathVariable("applicationId") String application,@RequestBody JsonNode body,@RequestHeader("Idempotency-Key") String key){return ServerResponseEntity.success(service.review(id(application),body,key));}
 @Override public ServerResponseEntity<MerchantActivationContext> context(long user,long shop){return ServerResponseEntity.success(service.context(user,shop));}
 @Override public ServerResponseEntity<Boolean> activate(MerchantActivationContext input){return ServerResponseEntity.success(service.activate(input));}
}
