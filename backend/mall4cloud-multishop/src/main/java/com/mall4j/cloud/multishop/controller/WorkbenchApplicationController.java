package com.mall4j.cloud.multishop.controller;
import com.mall4j.cloud.api.multishop.feign.WorkbenchApplicationFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.multishop.service.ShopApplicationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;
@RestController public class WorkbenchApplicationController implements WorkbenchApplicationFeignClient {
 private final JdbcTemplate jdbc;private final ShopApplicationService applications;
 public WorkbenchApplicationController(JdbcTemplate jdbc,ShopApplicationService applications){this.jdbc=jdbc;this.applications=applications;}
 @Override public ServerResponseEntity<Map<String,Object>> facts(){long count=jdbc.queryForObject("SELECT COUNT(*) FROM morrow_shop_application WHERE status='SUBMITTED'",Long.class);return ServerResponseEntity.success(Map.of("pendingApplications",count,"recentApplications",applications.workbenchApplications()));}
}
