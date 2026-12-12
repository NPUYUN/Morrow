package com.mall4j.cloud.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.BusinessAccess;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.mall4j.cloud.common.util.BusinessInput.*;

@Service
public class NoticeService {
    private final JdbcTemplate jdbc; private final BusinessAccess access; private final SegmentFeignClient leaf;
    private static final DateTimeFormatter SQL_TIME=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneOffset.UTC);
    private static final String SELECT="SELECT notice_id,title,content,status,version,DATE_FORMAT(starts_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS startsAt,DATE_FORMAT(ends_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS endsAt FROM morrow_platform_notice";
    public NoticeService(JdbcTemplate jdbc,BusinessAccess access,SegmentFeignClient leaf){this.jdbc=jdbc;this.access=access;this.leaf=leaf;}
    public Map<String,Object> page(int page,int size,String keyword,Integer status) {
        access.require(2,"/p/notices/page",1);com.mall4j.cloud.common.util.BusinessInput.page(page,size);
        if(keyword!=null && (keyword.length()>100 || keyword.chars().anyMatch(Character::isISOControl))) throw field("keyword","关键词无效");
        if(status!=null && status!=0 && status!=1) throw field("status","状态无效");
        String where=" WHERE deleted=0 AND (? IS NULL OR status=?) AND (? IS NULL OR LOCATE(?,title)>0)";
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM morrow_platform_notice"+where,Long.class,status,status,keyword,keyword);
        var rows=jdbc.queryForList(SELECT+where+" ORDER BY starts_at DESC,notice_id DESC LIMIT ? OFFSET ?",status,status,keyword,keyword,size,(page-1)*size);
        return Map.of("list",rows.stream().map(this::view).toList(),"total",total,"pageNum",page,"pageSize",size,"pages",(total+size-1)/size);
    }
    public Map<String,Object> detail(long id){access.require(2,"/p/notices",1);return load(id);}
    public List<Object> visible(){return new ArrayList<>(jdbc.queryForList(SELECT+" WHERE deleted=0 AND status=1 AND starts_at<=UTC_TIMESTAMP(3) AND ends_at>UTC_TIMESTAMP(3) ORDER BY starts_at DESC,notice_id DESC LIMIT 20").stream().map(this::view).toList());}
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> write(JsonNode input,boolean update) {
        var actor=access.require(2,"/p/notices",update?3:2);
        fields(input,update?Set.of("noticeId","version","title","content","startsAt","endsAt","status"):Set.of("title","content","startsAt","endsAt","status"),"title","content","startsAt","endsAt","status");
        String title=text(input,"title",1,100),content=sanitize(text(input,"content",1,10000));
        Instant start=time(input,"startsAt"),end=time(input,"endsAt");if(!end.isAfter(start))throw field("endsAt","结束时间须晚于开始时间");
        int status=(int)number(input,"status",0,1),version=update?version(input):0;long id;
        if(update){id=id(input,"noticeId");var rows=jdbc.queryForList("SELECT version FROM morrow_platform_notice WHERE notice_id=? AND deleted=0 FOR UPDATE",id);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");if(((Number)rows.get(0).get("version")).intValue()!=version)throw ApiV1Exception.rejected("VERSION_CONFLICT");}
        else {var response=leaf.getSegmentId("mall4cloud-platform-notice");if(response==null||!response.isSuccess()||response.getData()==null||response.getData()<1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");id=response.getData();}
        if(update){if(jdbc.update("UPDATE morrow_platform_notice SET title=?,content=?,starts_at=?,ends_at=?,status=?,version=version+1 WHERE notice_id=? AND version=? AND deleted=0",title,content,SQL_TIME.format(start),SQL_TIME.format(end),status,id,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");}
        else jdbc.update("INSERT INTO morrow_platform_notice(notice_id,title,content,starts_at,ends_at,status) VALUES(?,?,?,?,?,?)",id,title,content,SQL_TIME.format(start),SQL_TIME.format(end),status);
        audit(actor.getUserId(),id,update?"NOTICE_UPDATE":"NOTICE_CREATE",version+1);return load(id);
    }
    @Transactional(rollbackFor=Exception.class)
    public void delete(long id,int version){var actor=access.require(2,"/p/notices",4);if(version<1)throw field("version","版本无效");if(jdbc.update("UPDATE morrow_platform_notice SET deleted=1,status=0,version=version+1 WHERE notice_id=? AND version=? AND deleted=0",id,version)!=1)throw ApiV1Exception.rejected("VERSION_CONFLICT");audit(actor.getUserId(),id,"NOTICE_DELETE",version+1);}
    private Map<String,Object> load(long id){var rows=jdbc.queryForList(SELECT+" WHERE notice_id=? AND deleted=0",id);if(rows.isEmpty())throw ApiV1Exception.rejected("NOT_FOUND");return view(rows.get(0));}
    private Map<String,Object> view(Map<String,Object> row){return Map.of("noticeId",row.get("notice_id").toString(),"title",row.get("title"),"content",row.get("content"),"status",((Number)row.get("status")).intValue(),"version",row.get("version"),"startsAt",row.get("startsAt"),"endsAt",row.get("endsAt"));}
    private void audit(long actor,long id,String action,int version){jdbc.update("INSERT INTO morrow_operation_audit(actor_id,sys_type,tenant_id,action,resource_type,resource_id,result,reason,request_id) VALUES(?,2,0,?,'NOTICE',?,'SUCCEEDED',?,?)",actor,action,Long.toString(id),"公告修订 "+version,UUID.randomUUID().toString());}
    private String sanitize(String value){
        String safe=org.springframework.web.util.HtmlUtils.htmlEscape(org.springframework.web.util.HtmlUtils.htmlUnescape(value));
        safe=safe.replaceAll("(?i)&lt;(/?)(p|br|strong|em|ul|ol|li|b|i)&gt;","<$1$2>");
        if(safe.length()>10000)throw field("content","清洗后内容超过10000字符");return safe;
    }
}
