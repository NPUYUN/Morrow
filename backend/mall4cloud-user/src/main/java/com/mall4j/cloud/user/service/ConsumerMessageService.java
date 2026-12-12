package com.mall4j.cloud.user.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.user.dto.ConsumerMessageEvent;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

@Service
public class ConsumerMessageService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public ConsumerMessageService(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc=jdbc; this.json=json; }

    @Transactional(readOnly=true)
    public Map<String,Object> page(int pageNum, int pageSize, boolean unreadOnly) {
        long user=owner();
        if(pageNum<1 || pageNum>500 || pageSize<1 || pageSize>100) throw invalid("pageNum", "分页参数无效");
        String filter=unreadOnly?" AND read_at IS NULL":"";
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM consumer_message WHERE user_id=? AND visible=1"+filter,Long.class,user);
        var list=jdbc.query("SELECT message_id,title,content,type,created_at,read_at,target_type,target_id FROM consumer_message WHERE user_id=? AND visible=1"+filter+" ORDER BY created_at DESC,message_id DESC LIMIT ? OFFSET ?",(rs,n)->{
            Map<String,Object> row=new LinkedHashMap<>();
            row.put("messageId",Long.toString(rs.getLong(1))); row.put("title",rs.getString(2)); row.put("content",rs.getString(3));
            row.put("type",rs.getString(4)); row.put("createdAt",rs.getObject(5,java.time.LocalDateTime.class).toInstant(java.time.ZoneOffset.UTC).toString());
            row.put("readAt",rs.getObject(6,java.time.LocalDateTime.class)==null?null:rs.getObject(6,java.time.LocalDateTime.class).toInstant(java.time.ZoneOffset.UTC).toString());
            Map<String,Object> target=new LinkedHashMap<>(); target.put("type",rs.getString(7)); target.put("id",rs.getString(8)); row.put("target",target);
            return row;
        },user,pageSize,(pageNum-1)*pageSize);
        return Map.of("list",list,"total",total,"pageNum",pageNum,"pageSize",pageSize,"pages",(total+pageSize-1)/pageSize,"unreadCount",count(user));
    }
    public Map<String,Long> unreadCount() { return Map.of("unreadCount",count(owner())); }
    private long count(long user) { return jdbc.queryForObject("SELECT COUNT(*) FROM consumer_message WHERE user_id=? AND visible=1 AND read_at IS NULL",Long.class,user); }

    @Transactional
    public void read(JsonNode input) {
        long user=owner();
        if(input==null || !input.isObject() || input.size()!=2 || !input.path("all").isBoolean() || !input.path("ids").isArray()) throw invalid("body","必须提供 ids 和 all");
        var ids=input.get("ids"); boolean all=input.get("all").booleanValue();
        if(ids.size()>100 || (all && !ids.isEmpty()) || (!all && ids.isEmpty())) throw invalid("ids","批量已读须提供1至100条消息，全部已读时 ids 留空");
        Set<Long> parsed=new LinkedHashSet<>();
        for(var id:ids) { if(!id.isTextual()) throw invalid("ids","消息编号无效"); parsed.add(id(id.asText())); }
        // The owner lock also serializes incoming messages, giving all=true a fixed operation boundary.
        lockUser(user);
        if(all) jdbc.update("UPDATE consumer_message SET read_at=UTC_TIMESTAMP(3) WHERE user_id=? AND visible=1 AND read_at IS NULL",user);
        else {
            String marks=String.join(",",Collections.nCopies(parsed.size(),"?"));
            List<Object> args=new ArrayList<>(); args.add(user); args.addAll(parsed);
            long owned=jdbc.queryForObject("SELECT COUNT(*) FROM consumer_message WHERE user_id=? AND visible=1 AND message_id IN ("+marks+")",Long.class,args.toArray());
            if(owned!=parsed.size()) throw ApiV1Exception.rejected("NOT_FOUND");
            jdbc.update("UPDATE consumer_message SET read_at=COALESCE(read_at,UTC_TIMESTAMP(3)) WHERE user_id=? AND visible=1 AND message_id IN ("+marks+")",args.toArray());
        }
    }
    @Transactional
    public String acceptOrderEvent(ConsumerMessageEvent event) {
        if(event==null || !Set.of("ORDER","AFTERSALE","SHOP_APPLICATION","SECURITY").contains(event.type()==null?"":event.type())
                || !Objects.equals(event.type(),event.targetType()) || event.userId()==null || event.userId()<=0) throw invalid("event","消息事件无效");
        id(event.targetId());
        if("SECURITY".equals(event.type()) && !Long.toString(event.userId()).equals(event.targetId()))throw invalid("event","安全消息归属无效");
        if(event.eventKey()==null || !event.eventKey().matches("[A-Za-z0-9:_-]{1,160}")) throw invalid("eventKey","事件编号无效");
        validateText(event.eventKey(),160,"eventKey"); validateText(event.title(),100,"title"); validateText(event.content(),2000,"content");
        try { Instant.parse(event.occurredAt()); } catch(Exception ex) { throw invalid("occurredAt","事件时间无效"); }
        return accept("SECURITY".equals(event.type())?"AUTH":"SHOP_APPLICATION".equals(event.type())?"MULTISHOP":"ORDER",event,false);
    }
    private String accept(String source,ConsumerMessageEvent event,boolean expiry) {
        lockUser(event.userId());
        String digest;
        try { digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(event))); }
        catch(Exception ex) { throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); }
        var existing=jdbc.queryForList("SELECT message_id,payload_hash FROM consumer_message WHERE source=? AND event_key=?",source,event.eventKey());
        if(!existing.isEmpty()) {
            if(!digest.equals(existing.get(0).get("payload_hash"))) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            return existing.get(0).get("message_id").toString();
        }
        var prefs=jdbc.queryForList("SELECT site_messages,sms_expiry_reminder,wechat_expiry_reminder FROM consumer_notification_preference WHERE user_id=?",event.userId());
        boolean site="SECURITY".equals(event.type()) || prefs.isEmpty() || flag(prefs.get(0).get("site_messages"));
        jdbc.update("INSERT INTO consumer_message(user_id,source,event_key,payload_hash,type,title,content,target_type,target_id,visible,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                event.userId(),source,event.eventKey(),digest,event.type(),event.title(),event.content(),event.targetType(),event.targetId(),site,java.time.LocalDateTime.ofInstant(Instant.parse(event.occurredAt()),java.time.ZoneOffset.UTC));
        long messageId=jdbc.queryForObject("SELECT message_id FROM consumer_message WHERE source=? AND event_key=?",Long.class,source,event.eventKey());
        if(expiry && !prefs.isEmpty()) {
            if(flag(prefs.get(0).get("sms_expiry_reminder"))) delivery(messageId,"SMS_TEST","TEST_RECORDED");
            // No subscription permission or real sender is inferred from a preference toggle.
            if(flag(prefs.get(0).get("wechat_expiry_reminder"))) delivery(messageId,"WECHAT","SKIPPED_PERMISSION");
        }
        return Long.toString(messageId);
    }
    private void delivery(long messageId,String channel,String status) {
        jdbc.update("INSERT INTO consumer_message_delivery(message_id,channel,status,mode) VALUES(?,?,?,?)",messageId,channel,status,"TEST");
    }
    @Transactional
    @io.seata.spring.annotation.GlobalLock(lockRetryTimes=0)
    public void remindBatch(long user,long batch) {
        lockUser(user);
        var rows=jdbc.queryForList("SELECT available_points,DATE_FORMAT(expires_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS expires_at FROM morrow_points_batch WHERE batch_id=? AND user_id=? AND expires_at<=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 3 DAY) FOR UPDATE",batch,user);
        if(rows.isEmpty()) return;
        var row=rows.get(0); var expiry=Instant.parse(row.get("expires_at").toString());
        if(!expiry.isAfter(Instant.now())) {
            jdbc.update("UPDATE morrow_points_expiry_notice_outbox SET status='SKIPPED' WHERE batch_id=? AND user_id=? AND status='PENDING'",batch,user);return;
        }
        if(((Number)row.get("available_points")).longValue()<=0) return;
        if(!jdbc.queryForList("SELECT message_id FROM consumer_message WHERE source='POINTS' AND event_key=?","expiry-"+batch).isEmpty()) {
            jdbc.update("UPDATE morrow_points_expiry_notice_outbox SET status='SENT' WHERE batch_id=? AND user_id=? AND status='PENDING'",batch,user);return;
        }
        accept("POINTS",new ConsumerMessageEvent("expiry-"+batch,user,"POINTS_EXPIRY","积分即将到期",
                row.get("available_points")+" 积分将在 "+expiry.atZone(java.time.ZoneId.of("Asia/Shanghai")).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))+"（北京时间）到期。",
                "POINTS",null,Instant.now().toString()),true);
        jdbc.update("UPDATE morrow_points_expiry_notice_outbox SET status='SENT' WHERE batch_id=? AND user_id=? AND status='PENDING'",batch,user);
    }
    private long owner() {
        var auth=AuthUserContext.get();
        if(auth==null || !Objects.equals(auth.getSysType(),0) || auth.getUserId()==null || auth.getUserId()<=0) throw ApiV1Exception.rejected("FORBIDDEN");
        long user=auth.getUserId();
        if(jdbc.queryForList("SELECT user_id FROM `user` WHERE user_id=? AND status=1",Long.class,user).isEmpty()) throw ApiV1Exception.rejected("NOT_FOUND");
        return user;
    }
    private void lockUser(long user) {
        if(jdbc.queryForList("SELECT user_id FROM `user` WHERE user_id=? AND status IN (0,1) FOR UPDATE",Long.class,user).isEmpty()) throw ApiV1Exception.rejected("NOT_FOUND");
    }
    private long id(String text) {
        try { if(text==null || !text.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException(); return Long.parseLong(text); }
        catch(Exception ex) { throw invalid("id","编号无效"); }
    }
    private void validateText(String value,int max,String field) {
        if(value==null || value.isBlank() || value.codePointCount(0,value.length())>max || value.chars().anyMatch(c->Character.isISOControl(c) && c!='\n')) throw invalid(field,"内容无效");
    }
    private boolean flag(Object value) { return Boolean.TRUE.equals(value) || (value instanceof Number n && n.intValue()!=0); }
    private ApiV1Exception invalid(String field,String message) { return ApiV1Exception.fieldError("VALIDATION_FAILED",field,message); }
}
