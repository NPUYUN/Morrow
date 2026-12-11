package com.mall4j.cloud.multishop.controller;
import com.mall4j.cloud.api.multishop.feign.WorkbenchApplicationFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;
@RestController public class WorkbenchApplicationController implements WorkbenchApplicationFeignClient {
 private final JdbcTemplate jdbc;public WorkbenchApplicationController(JdbcTemplate jdbc){this.jdbc=jdbc;}
 @Override public ServerResponseEntity<Map<String,Object>> facts(){long count=jdbc.queryForObject("SELECT COUNT(*) FROM morrow_shop_application WHERE status='SUBMITTED'",Long.class);var rows=jdbc.query("SELECT application_id,JSON_UNQUOTE(JSON_EXTRACT(details_json,'$.shopName')),status,DATE_FORMAT(submitted_at,'%Y-%m-%dT%H:%i:%s.%fZ'),shop_id,version FROM morrow_shop_application WHERE status<>'DRAFT' ORDER BY submitted_at DESC,application_id DESC LIMIT 5",(rs,n)->{Map<String,Object> row=new LinkedHashMap<>();row.put("applicationId",Long.toString(rs.getLong(1)));row.put("shopName",rs.getString(2));row.put("status",rs.getString(3));row.put("submittedAt",rs.getString(4));row.put("shopId",rs.getObject(5)==null?null:Long.toString(rs.getLong(5)));row.put("version",rs.getInt(6));return row;});return ServerResponseEntity.success(Map.of("pendingApplications",count,"recentApplications",rows));}
}
