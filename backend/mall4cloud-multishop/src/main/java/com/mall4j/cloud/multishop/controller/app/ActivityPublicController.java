package com.mall4j.cloud.multishop.controller.app;
import com.mall4j.cloud.multishop.service.ActivityManagementService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
@RequestMapping("/ua/activities")
public class ActivityPublicController {
 private final ActivityManagementService service;
 public ActivityPublicController(ActivityManagementService service){this.service=service;}
 @GetMapping("/page") public ServerResponseEntity<Map<String,Object>> page(@RequestParam(defaultValue="1") int pageNum,@RequestParam(defaultValue="20") int pageSize){return ServerResponseEntity.success(service.publicPage(pageNum,pageSize));}
 @GetMapping("/{activityId}") public ServerResponseEntity<Map<String,Object>> detail(@PathVariable String activityId){return ServerResponseEntity.success(service.publicDetail(activityId));}
}
