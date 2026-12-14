package com.mall4j.cloud.multishop.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.multishop.service.StorefrontContentService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
public class StorefrontContentController {
 private final StorefrontContentService content;
 public StorefrontContentController(StorefrontContentService content){this.content=content;}
 @GetMapping("/{role:m|p}/storefront/{resource:sections|banners}") public ServerResponseEntity<Map<String,Object>> list(@PathVariable String role,@PathVariable String resource){return ServerResponseEntity.success(content.list(role,resource));}
 @PostMapping("/{role:m|p}/storefront/{resource:sections|banners}") public ServerResponseEntity<Map<String,Object>> create(@PathVariable String role,@PathVariable String resource,@RequestBody JsonNode body){return ServerResponseEntity.success(content.save(role,resource,body,false));}
 @PutMapping("/{role:m|p}/storefront/{resource:sections|banners}") public ServerResponseEntity<Map<String,Object>> update(@PathVariable String role,@PathVariable String resource,@RequestBody JsonNode body){return ServerResponseEntity.success(content.save(role,resource,body,true));}
 @PostMapping("/{role:m|p}/storefront/{resource:sections|banners}/{id}/{action:publish|disable|delete}") public ServerResponseEntity<Map<String,Object>> action(@PathVariable String role,@PathVariable String resource,@PathVariable String id,@PathVariable String action,@RequestBody JsonNode body){if(body==null||body.size()!=1||!body.path("version").isIntegralNumber()||!body.path("version").canConvertToInt())throw ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(content.action(role,resource,id,body.path("version").longValue(),action));}
 @GetMapping("/ua/storefront/home") public ServerResponseEntity<Map<String,Object>> home(@RequestParam(defaultValue="0") long shopId,@RequestParam(defaultValue="WEB") String client){return ServerResponseEntity.success(content.home(shopId,client));}
}
