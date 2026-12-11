package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.user.feign.UserAddrFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.model.AftersaleEntity;
import com.mall4j.cloud.order.model.AftersaleEventEntity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Statement;
import java.time.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/** Explicit TEST carrier. Appointment/replay never performs receipt, inspection, refund or restock. */
@Service
public class TestPickupService {
    private final JdbcTemplate jdbc;
    private final AftersaleMapper aftersales;
    private final ConsumerOrderQueryService consumers;
    private final UserAddrFeignClient addresses;
    private final ConsumerMessageOutbox messages;
    private final ObjectMapper json;
    @Value("${morrow.pickup.test-enabled:false}") private boolean enabled;
    public TestPickupService(JdbcTemplate jdbc,AftersaleMapper aftersales,ConsumerOrderQueryService consumers,
                             UserAddrFeignClient addresses,ConsumerMessageOutbox messages,ObjectMapper json) {
        this.jdbc=jdbc;this.aftersales=aftersales;this.consumers=consumers;this.addresses=addresses;this.messages=messages;this.json=json;
    }
    @Transactional
    public List<Map<String,Object>> slots(String rawId) {
        long owner=owner(),id=id(rawId,"aftersaleId");
        AftersaleEntity application=aftersales.getOwned(id,owner);
        requireBookable(application);
        LocalDate tomorrow=LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1);
        for(int d=0;d<3;d++) for(int hour:List.of(9,14)) {
            Instant start=tomorrow.plusDays(d).atTime(hour,0).atZone(ZoneId.of("Asia/Shanghai")).toInstant();
            jdbc.update("INSERT IGNORE INTO order_test_pickup_slot(starts_at,ends_at) VALUES(?,?)",utc(start),utc(start.plusSeconds(7200)));
        }
        return jdbc.query("SELECT slot_id,starts_at,ends_at,booked,capacity FROM order_test_pickup_slot WHERE starts_at>=? AND starts_at<? ORDER BY starts_at",
                (rs,n)->Map.<String,Object>of("timeSlotId",Long.toString(rs.getLong(1)),"startsAt",rs.getObject(2,LocalDateTime.class).toInstant(ZoneOffset.UTC).toString(),"endsAt",rs.getObject(3,LocalDateTime.class).toInstant(ZoneOffset.UTC).toString(),"available",rs.getInt(4)<rs.getInt(5)),
                utc(tomorrow.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant()),utc(tomorrow.plusDays(3).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant()));
    }
    @Transactional
    @io.seata.spring.annotation.GlobalLock(lockRetryTimes=0)
    public Map<String,Object> book(String rawId,JsonNode input,String key) {
        long owner=owner(),id=id(rawId,"aftersaleId");
        if(key==null || !key.matches("[A-Za-z0-9_-]{16,128}")) throw invalid("Idempotency-Key","幂等键无效");
        if(input==null || !input.isObject() || input.size()!=3 || !input.path("addressId").isTextual()
                || !input.path("timeSlotId").isTextual() || !input.path("version").isIntegralNumber()
                || !input.path("version").canConvertToInt() || input.path("version").intValue()<1) throw invalid("body","取件参数无效");
        long addressId=id(input.path("addressId").asText(),"addressId"),slotId=id(input.path("timeSlotId").asText(),"timeSlotId");
        int version=input.get("version").intValue();
        String hash=digest(id+"|"+addressId+"|"+slotId+"|"+version);
        // Stable ownership lock serializes retries, concurrent self-send and merchant decisions.
        AftersaleEntity application=aftersales.lockOwned(id,owner);
        if(application==null) throw ApiV1Exception.rejected("NOT_FOUND");
        var previous=jdbc.queryForList("SELECT aftersale_id,request_hash FROM order_test_pickup WHERE user_id=? AND idempotency_key=?",owner,key);
        if(!previous.isEmpty()) {
            if(((Number)previous.get(0).get("aftersale_id")).longValue()!=id || !hash.equals(previous.get(0).get("request_hash"))) throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            return result(id,owner);
        }
        requireBookable(application);
        if(application.getVersion()!=version) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        var returnInfo=aftersales.getReturnInfo(id);
        if(returnInfo==null || returnInfo.getSubmittedAt()!=null || returnInfo.getReturnAddressJson()==null) throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
        var addressResponse=addresses.ownedSnapshot(owner,addressId);
        if(addressResponse==null || !addressResponse.isSuccess() || addressResponse.getData()==null) throw ApiV1Exception.rejected("ADDRESS_REQUIRED");
        Map<String,Object> address=addressResponse.getData();
        if(!Long.toString(addressId).equals(String.valueOf(address.get("addrId"))) || address.get("unavailableReason")!=null
                || List.of("consignee","mobile","provinceId","cityId","areaId","province","city","area","addr").stream().anyMatch(f->address.get(f)==null || address.get(f).toString().isBlank())) throw ApiV1Exception.rejected("ADDRESS_REQUIRED");
        if(jdbc.update("UPDATE order_test_pickup_slot SET booked=booked+1 WHERE slot_id=? AND booked<capacity AND starts_at>UTC_TIMESTAMP(3)",slotId)!=1) throw ApiV1Exception.fieldError("PICKUP_UNAVAILABLE","timeSlotId","时段已过期或已约满，请重新选择");
        String tracking="TESTPU"+UUID.randomUUID().toString().replace("-","").toUpperCase(Locale.ROOT);
        GeneratedKeyHolder generated=new GeneratedKeyHolder();
        jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO order_test_pickup(aftersale_id,user_id,slot_id,idempotency_key,request_hash,address_snapshot,return_address_snapshot,tracking_number) VALUES(?,?,?,?,?,CAST(? AS JSON),CAST(? AS JSON),?)",Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1,id);statement.setLong(2,owner);statement.setLong(3,slotId);statement.setString(4,key);statement.setString(5,hash);
            statement.setString(6,encode(address));statement.setString(7,returnInfo.getReturnAddressJson());statement.setString(8,tracking);return statement;},generated);
        long appointment=Objects.requireNonNull(generated.getKey()).longValue();
        if(jdbc.update("UPDATE order_aftersale_return SET pickup_appointment_id=?,carrier_code='TEST_PICKUP',tracking_number=?,shipment_mode='TEST',submitted_at=UTC_TIMESTAMP(3),update_time=UTC_TIMESTAMP(3) WHERE aftersale_id=? AND submitted_at IS NULL",appointment,tracking,id)!=1
                || aftersales.changeStatus(id,application.getShopId(),version,"WAIT_RETURN","RETURNING",null,null,null)!=1) throw ApiV1Exception.rejected("VERSION_CONFLICT");
        jdbc.update("INSERT INTO order_test_pickup_event(appointment_id,status,occurred_at,description) VALUES(?,'CREATED',UTC_TIMESTAMP(3),'TEST：已预约取件，尚未揽收')",appointment);
        event(id,"TEST_PICKUP_BOOKED","TEST 取件预约成功","测试运单 "+tracking+"；等待预约时段揽收");
        return result(id,owner);
    }
    @Transactional(readOnly=true)
    public Map<String,Object> current(String rawId) {
        long owner=owner(),id=id(rawId,"aftersaleId");
        if(aftersales.getOwned(id,owner)==null) throw ApiV1Exception.rejected("NOT_FOUND");
        return result(id,owner);
    }
    private Map<String,Object> result(long id,long owner) {
        var rows=jdbc.queryForList("SELECT p.*,CAST(p.address_snapshot AS CHAR) AS address_json,DATE_FORMAT(p.updated_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS updated_time,DATE_FORMAT(s.starts_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS starts_at,DATE_FORMAT(s.ends_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS ends_at FROM order_test_pickup p JOIN order_test_pickup_slot s ON s.slot_id=p.slot_id WHERE p.aftersale_id=? AND p.user_id=?",id,owner);
        if(rows.isEmpty()) return null;
        var row=rows.get(0); long appointment=((Number)row.get("appointment_id")).longValue();
        var events=jdbc.query("SELECT occurred_at,status,description FROM order_test_pickup_event WHERE appointment_id=? ORDER BY occurred_at,status",(rs,n)->Map.of("time",rs.getObject(1,LocalDateTime.class).toInstant(ZoneOffset.UTC).toString(),"status",rs.getString(2),"description",rs.getString(3),"location","TEST"),appointment);
        Map<String,Object> logistics=new LinkedHashMap<>();logistics.put("carrierCode","TEST_PICKUP");logistics.put("carrierName","TEST 取件通道");logistics.put("trackingNumber",row.get("tracking_number"));logistics.put("mode","TEST");logistics.put("status",row.get("stage"));logistics.put("events",events);logistics.put("updatedAt",iso(row.get("updated_time")));logistics.put("unavailableReason",null);
        Map<String,Object> result=new LinkedHashMap<>();result.put("appointmentId",Long.toString(appointment));result.put("aftersaleId",Long.toString(id));result.put("status",row.get("status"));result.put("logistics",logistics);
        result.put("timeSlotId",row.get("slot_id").toString());result.put("requestKey",row.get("idempotency_key"));
        result.put("startsAt",iso(row.get("starts_at")));result.put("endsAt",iso(row.get("ends_at")));result.put("address",decode(row.get("address_json")));
        return result;
    }
    @Transactional
    @io.seata.spring.annotation.GlobalLock(lockRetryTimes=0)
    public void replay(long aftersaleId) {
        var application=jdbc.queryForList("SELECT status FROM order_aftersale WHERE aftersale_id=? FOR UPDATE",aftersaleId);
        if(application.isEmpty()) return;
        var slots=jdbc.queryForList("SELECT slot_id FROM order_test_pickup WHERE aftersale_id=? FOR UPDATE",Long.class,aftersaleId);
        for(long slot:slots.stream().distinct().sorted().toList())jdbc.queryForList("SELECT slot_id FROM order_test_pickup_slot WHERE slot_id=? FOR UPDATE",slot);
        var rows=jdbc.queryForList("SELECT p.appointment_id,p.stage,p.status,DATE_FORMAT(s.starts_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS starts_at,DATE_FORMAT(s.ends_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS ends_at FROM order_test_pickup p JOIN order_test_pickup_slot s ON s.slot_id=p.slot_id WHERE p.aftersale_id=?",aftersaleId);
        if(rows.isEmpty() || !"BOOKED".equals(rows.get(0).get("status"))) return;
        var row=rows.get(0);long appointment=((Number)row.get("appointment_id")).longValue();Instant now=Instant.now();
        if(!"RETURNING".equals(application.get(0).get("status"))) return;
        Instant start=Instant.parse(row.get("starts_at").toString()),end=Instant.parse(row.get("ends_at").toString());
        if(now.isBefore(start)) return;
        String stage="COLLECTED";
        replayEvent(appointment,aftersaleId,"COLLECTED",start,"TEST：预约时段已揽收");
        if(!now.isBefore(start.plusSeconds(3600))) { stage="IN_TRANSIT";replayEvent(appointment,aftersaleId,stage,start.plusSeconds(3600),"TEST：退件运输中"); }
        if(!now.isBefore(end)) { stage="DELIVERED";replayEvent(appointment,aftersaleId,stage,end,"TEST：退件已送达，等待商家确认收货与验货"); }
        jdbc.update("UPDATE order_test_pickup SET stage=?,updated_at=? WHERE appointment_id=?",stage,utc(stage.equals("DELIVERED")?end:stage.equals("IN_TRANSIT")?start.plusSeconds(3600):start),appointment);
    }
    private void replayEvent(long appointment,long aftersale,String stage,Instant at,String text) {
        if(jdbc.update("INSERT IGNORE INTO order_test_pickup_event(appointment_id,status,occurred_at,description) VALUES(?,?,?,?)",appointment,stage,utc(at),text)==1)
            event(aftersale,"TEST_PICKUP_"+stage,text,text);
    }
    private void event(long id,String code,String title,String content) {
        AftersaleEventEntity event=new AftersaleEventEntity();event.setAftersaleId(id);event.setCode(code);event.setTitle(title);event.setContent(content);event.setActorType("SYSTEM");
        if(aftersales.insertEvent(event)!=1) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE"); messages.aftersale(event.getEventId());
    }
    private void requireBookable(AftersaleEntity application) {
        if(application==null) throw ApiV1Exception.rejected("NOT_FOUND");
        if(!enabled) throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(!"RETURN_REFUND".equals(application.getType()) || !"WAIT_RETURN".equals(application.getStatus())) throw ApiV1Exception.rejected("AFTERSALE_STATE_CONFLICT");
    }
    private long owner() { return consumers.requireConsumerUserId(AuthUserContext.get()); }
    private long id(String value,String field) {
        try { if(value==null || !value.matches("[1-9][0-9]{0,18}")) throw new IllegalArgumentException(); return Long.parseLong(value); }
        catch(Exception ex) { throw invalid(field,"编号无效"); }
    }
    private String encode(Object value) { try { return json.writeValueAsString(value); } catch(Exception ex) { throw new IllegalStateException("Cannot snapshot address",ex); } }
    private Object decode(Object value) { try { return json.readTree(value.toString()); } catch(Exception ex) { throw new IllegalStateException("Invalid persisted address",ex); } }
    private String iso(Object value) { return Instant.parse(value.toString()).toString(); }
    private LocalDateTime utc(Instant value) { return LocalDateTime.ofInstant(value,ZoneOffset.UTC); }
    private String digest(String value) { try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); } catch(Exception ex) { throw new IllegalStateException(ex); } }
    private ApiV1Exception invalid(String field,String text) { return ApiV1Exception.fieldError("VALIDATION_FAILED",field,text); }
}
