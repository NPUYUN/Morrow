package com.mall4j.cloud.common.database.util;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Instant;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;
/** Owner-scoped audit projection; values come only from persisted successful operations. */
public final class AuditLogReader {
    private AuditLogReader() {}
    public static Map<String,Object> page(JdbcTemplate jdbc,int sysType,long tenant,int page,int size,String resource,String actor,String start,String end) {
        com.mall4j.cloud.common.util.BusinessInput.page(page,size);
        if(resource!=null && (resource.length()>128 || resource.chars().anyMatch(Character::isISOControl)))throw field("resourceId","资源ID无效");
        Long actorId=actor==null?null:id(actor);
        String from=utc(start,"startsAt"),until=utc(end,"endsAt");
        if(from!=null && until!=null && from.compareTo(until)>=0)throw field("endsAt","结束时间须晚于开始时间");
        String where=" WHERE sys_type=? AND tenant_id=? AND (? IS NULL OR resource_id=?) AND (? IS NULL OR actor_id=?) AND (? IS NULL OR created_at>=?) AND (? IS NULL OR created_at<=?)";
        Object[] args={sysType,tenant,resource,resource,actorId,actorId,from,from,until,until};
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM morrow_operation_audit"+where,Long.class,args);
        var params=new ArrayList<Object>(Arrays.asList(args));params.add(size);params.add((page-1)*size);
        var rows=jdbc.queryForList("SELECT CAST(audit_id AS CHAR) AS auditId,CAST(actor_id AS CHAR) AS actorId,sys_type AS sysType,CAST(tenant_id AS CHAR) AS tenantId,action,resource_type AS resourceType,resource_id AS resourceId,result,reason,request_id AS requestId,DATE_FORMAT(created_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS createdAt FROM morrow_operation_audit"+where+" ORDER BY created_at DESC,audit_id DESC LIMIT ? OFFSET ?",params.toArray());
        return Map.of("list",rows,"total",total,"pageNum",page,"pageSize",size,"pages",(total+size-1)/size);
    }
    private static String utc(String value,String field){if(value==null)return null;try{return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(java.time.ZoneOffset.UTC).format(Instant.parse(value));}catch(Exception ex){throw field(field,"时间须为带时区ISO8601");}}
}
