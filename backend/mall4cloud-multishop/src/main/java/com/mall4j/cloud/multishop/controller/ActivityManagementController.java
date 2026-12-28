package com.mall4j.cloud.multishop.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.multishop.service.ActivityManagementService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@RequestMapping("/{role:m|p}/activities")
public class ActivityManagementController {
 private final ActivityManagementService service;
 public ActivityManagementController(ActivityManagementService service){this.service=service;}
 @GetMapping("/page") public ServerResponseEntity<Map<String,Object>> page(@PathVariable String role,@RequestParam(defaultValue="1") int pageNum,@RequestParam(defaultValue="20") int pageSize,@RequestParam(required=false) String keyword){return ServerResponseEntity.success(service.page(role,pageNum,pageSize,keyword));}
 @GetMapping public ServerResponseEntity<Map<String,Object>> detail(@PathVariable String role,@RequestParam String activityId){return ServerResponseEntity.success(service.detail(role,activityId));}
 @PostMapping public ServerResponseEntity<Map<String,Object>> create(@PathVariable String role,@RequestBody JsonNode body){return ServerResponseEntity.success(service.save(role,body,false));}
 @PutMapping public ServerResponseEntity<Map<String,Object>> update(@PathVariable String role,@RequestBody JsonNode body){return ServerResponseEntity.success(service.save(role,body,true));}
 @DeleteMapping public ServerResponseEntity<Void> delete(@PathVariable String role,@RequestParam String activityId,@RequestParam long version){service.delete(role,activityId,version);return ServerResponseEntity.success();}
 @PostMapping("/{activityId}/{action:publish|disable}") public ServerResponseEntity<Map<String,Object>> action(@PathVariable String role,@PathVariable String activityId,@PathVariable String action,@RequestHeader("Idempotency-Key") String key,@RequestBody JsonNode body){if(body==null||!body.isObject()||body.size()!=(action.equals("disable")?2:1)||!body.path("version").isIntegralNumber()||!body.path("version").canConvertToLong()||action.equals("disable")&&!body.path("reason").isTextual())throw com.mall4j.cloud.common.exception.ApiV1Exception.rejected("VALIDATION_FAILED");return ServerResponseEntity.success(service.action(role,activityId,action,body.path("version").longValue(),key,action.equals("disable")?body.path("reason").textValue():null));}
}
