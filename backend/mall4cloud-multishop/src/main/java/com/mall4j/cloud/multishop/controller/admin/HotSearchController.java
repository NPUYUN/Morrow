package com.mall4j.cloud.multishop.controller.admin;
import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.multishop.service.HotSearchManagementService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController("adminHotSearchController")
@RequestMapping("/admin/hot_search")
public class HotSearchController {
 private final HotSearchManagementService content;
 public HotSearchController(HotSearchManagementService content){this.content=content;}
 @GetMapping("/page") public ServerResponseEntity<Map<String,Object>> page(@RequestParam(defaultValue="1")int pageNum,@RequestParam(defaultValue="20")int pageSize,@RequestParam(required=false)String keyword,@RequestParam(required=false)Integer status){return ServerResponseEntity.success(content.page(pageNum,pageSize,keyword,status));}
 @GetMapping public ServerResponseEntity<Map<String,Object>> detail(@RequestParam long hotSearchId){return ServerResponseEntity.success(content.detail(hotSearchId));}
 @PostMapping public ServerResponseEntity<Map<String,Object>> create(@RequestBody JsonNode body){return ServerResponseEntity.success(content.save(body,false));}
 @PutMapping public ServerResponseEntity<Map<String,Object>> update(@RequestBody JsonNode body){return ServerResponseEntity.success(content.save(body,true));}
 @DeleteMapping public ServerResponseEntity<Void> delete(@RequestParam long hotSearchId,@RequestParam long version){content.delete(hotSearchId,version);return ServerResponseEntity.success();}
}
