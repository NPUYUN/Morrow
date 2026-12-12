package com.mall4j.cloud.multishop.controller;
import com.mall4j.cloud.common.database.util.AuditLogReader;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.BusinessAccess;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
public class AuditLogController {
    private final JdbcTemplate jdbc;private final BusinessAccess access;
    public AuditLogController(JdbcTemplate jdbc,BusinessAccess access){this.jdbc=jdbc;this.access=access;}
    @GetMapping("/m/audit-logs/page")
    public ServerResponseEntity<Map<String,Object>> page(@RequestParam(defaultValue="1") int pageNum,@RequestParam(defaultValue="20") int pageSize,@RequestParam(required=false) String resourceId){var actor=access.require(1,"/m/audit-logs/page",1);return ServerResponseEntity.success(AuditLogReader.page(jdbc,1,actor.getTenantId(),pageNum,pageSize,resourceId,null,null,null));}
}
