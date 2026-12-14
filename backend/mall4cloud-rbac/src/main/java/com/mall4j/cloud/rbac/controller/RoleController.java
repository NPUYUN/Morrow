package com.mall4j.cloud.rbac.controller;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.rbac.service.ManagementRoleService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.*;
@RestController
@RequestMapping("/role")
public class RoleController {
 private final ManagementRoleService service;
 public RoleController(ManagementRoleService service){this.service=service;}
 @GetMapping("/page") public ServerResponseEntity<Map<String,Object>> page(@RequestParam(defaultValue="1") int pageNum,@RequestParam(defaultValue="20") int pageSize,@RequestParam(required=false) String keyword){return ServerResponseEntity.success(service.page(pageNum,pageSize,keyword));}
 @GetMapping("/list") public ServerResponseEntity<List<Map<String,Object>>> list(){return ServerResponseEntity.success(service.list());}
 @GetMapping public ServerResponseEntity<Map<String,Object>> detail(@RequestParam long roleId){return ServerResponseEntity.success(service.get(roleId));}
 @PostMapping public ServerResponseEntity<Map<String,Object>> create(@RequestBody JsonNode body){return ServerResponseEntity.success(service.get(service.save(body,false)));}
 @PutMapping public ServerResponseEntity<Map<String,Object>> update(@RequestBody JsonNode body){return ServerResponseEntity.success(service.get(service.save(body,true)));}
 @DeleteMapping public ServerResponseEntity<Void> delete(@RequestParam long roleId,@RequestParam int version){service.delete(roleId,version);return ServerResponseEntity.success();}
}
