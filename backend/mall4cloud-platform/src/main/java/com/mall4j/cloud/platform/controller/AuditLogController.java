package com.mall4j.cloud.platform.controller;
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
    @GetMapping("/p/audit-logs/page")
    public ServerResponseEntity<Map<String,Object>> page(@RequestParam(defaultValue="1") int pageNum,@RequestParam(defaultValue="20") int pageSize,@RequestParam(required=false) String resourceId,@RequestParam(required=false) String actorId,@RequestParam(required=false) String startsAt,@RequestParam(required=false) String endsAt){access.require(2,"/p/audit-logs/page",1);return ServerResponseEntity.success(AuditLogReader.page(jdbc,2,0,pageNum,pageSize,resourceId,actorId,startsAt,endsAt));}
}
