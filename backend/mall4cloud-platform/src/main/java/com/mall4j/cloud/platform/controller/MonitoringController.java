package com.mall4j.cloud.platform.controller;
import com.mall4j.cloud.platform.service.MonitoringService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.*;
@RestController public class MonitoringController {
 private final MonitoringService service;public MonitoringController(MonitoringService service){this.service=service;}
 @GetMapping("/p/monitoring") public ServerResponseEntity<List<Map<String,Object>>> read(){return ServerResponseEntity.success(service.read());}
}
