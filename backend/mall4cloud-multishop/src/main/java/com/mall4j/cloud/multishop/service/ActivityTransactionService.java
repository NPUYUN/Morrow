package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.multishop.dto.*;
import com.mall4j.cloud.api.multishop.vo.ActivityOffer;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import io.seata.spring.annotation.GlobalLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** R19 capacity and quota are reserved with ordinary inventory, through the caller's Seata transaction. */
@Service
public class ActivityTransactionService {
    private final JdbcTemplate jdbc;
    @Value("${morrow.marketing.transactions-enabled:false}") private boolean enabled;
    public ActivityTransactionService(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public List<ActivityOffer> preview(ActivityPreviewRequest request){
        if(request==null || request.skuId()==null || request.skuId()<=0 || request.userId()!=null && request.userId()<=0 || request.quantity()<1 || request.quantity()>999 || request.existingOrderItemIds()!=null && request.existingOrderItemIds().size()>1000)throw ApiV1Exception.rejected("VALIDATION_FAILED");
        if(!enabled)return List.of();
        var rows=jdbc.queryForList("SELECT a.activity_id,a.version,s.activity_price_fee,s.activity_stock,s.reserved_stock,s.sold_stock,s.per_user_limit FROM morrow_marketing_activity a JOIN morrow_marketing_activity_sku s ON s.activity_id=a.activity_id WHERE s.sku_id=? AND a.status IN ('ACTIVE','SCHEDULED') AND a.starts_at<=UTC_TIMESTAMP(3) AND a.ends_at>UTC_TIMESTAMP(3) ORDER BY s.activity_price_fee,a.activity_id",request.skuId());
        List<ActivityOffer> offers=new ArrayList<>();
        for(var row:rows){long activity=n(row,"activity_id"),own=ownReserved(request,activity),reserved=0,purchased=0;
            if(request.userId()!=null){var quotas=jdbc.queryForList("SELECT reserved_quantity,purchased_quantity FROM morrow_marketing_activity_user_quota WHERE activity_id=? AND sku_id=? AND user_id=?",activity,request.skuId(),request.userId());if(!quotas.isEmpty()){reserved=n(quotas.get(0),"reserved_quantity");purchased=n(quotas.get(0),"purchased_quantity");}}
            long available=n(row,"activity_stock")-n(row,"reserved_stock")-n(row,"sold_stock")+own,remaining=n(row,"per_user_limit")-reserved-purchased+own;
            offers.add(new ActivityOffer(Long.toString(activity),n(row,"activity_price_fee"),Math.toIntExact(n(row,"version")),Math.toIntExact(Math.max(0,available)),Math.toIntExact(Math.max(0,remaining))));
        }
        return offers;
    }
    private long ownReserved(ActivityPreviewRequest request,long activity){
        if(request.userId()==null || request.existingOrderItemIds()==null || request.existingOrderItemIds().isEmpty())return 0;
        var ids=request.existingOrderItemIds();if(ids.stream().anyMatch(id->id==null || id<=0))throw ApiV1Exception.rejected("VALIDATION_FAILED");
        String marks=String.join(",",Collections.nCopies(ids.size(),"?"));List<Object> args=new ArrayList<>(List.of(request.userId(),activity,request.skuId()));args.addAll(ids);
        return jdbc.queryForObject("SELECT COALESCE(SUM(quantity),0) FROM morrow_marketing_activity_reservation WHERE user_id=? AND activity_id=? AND sku_id=? AND status='RESERVED' AND order_item_id IN ("+marks+")",Long.class,args.toArray());
    }
    @Transactional(rollbackFor=Exception.class) @GlobalLock(lockRetryTimes=0)
    public Map<String,Object> reserve(ActivityReservationRequest request){
        if(request==null || request.userId()==null || request.userId()<=0 || !group(request.paymentGroupId()) || request.sourcePaymentGroupId()!=null && !group(request.sourcePaymentGroupId()) || request.lines()==null || request.lines().size()>1000)throw ApiV1Exception.rejected("VALIDATION_FAILED");
        var lines=new ArrayList<>(request.lines());Set<Long> unique=new HashSet<>();
        for(var line:lines)if(line==null || line.orderItemId()==null || line.orderItemId()<=0 || !unique.add(line.orderItemId()) || line.skuId()==null || line.skuId()<=0 || line.quantity()<1 || line.quantity()>999 || line.unitPriceFee()<0 || line.unitPriceFee()>1_000_000_000_000L || line.activityId()!=null && (line.activityId()<=0 || line.activityVersion()==null || line.activityVersion()<1))throw ApiV1Exception.rejected("VALIDATION_FAILED");
        lines.sort(Comparator.comparing(ActivityReservationRequest.Line::skuId).thenComparing(ActivityReservationRequest.Line::orderItemId));
        for(var line:lines)reserveLine(request,line);
        return Map.of("status","RESERVED","paymentGroupId",request.paymentGroupId(),"lineCount",lines.size());
    }
    private void reserveLine(ActivityReservationRequest request,ActivityReservationRequest.Line line){
        long user=request.userId();var old=jdbc.queryForList("SELECT * FROM morrow_marketing_activity_reservation WHERE order_item_id=? FOR UPDATE",line.orderItemId());
        String digest=hash(user+"|"+request.paymentGroupId()+"|"+line.toString());Map<String,Object> previous=old.isEmpty()?null:old.get(0);
        if(previous!=null){
            if(n(previous,"user_id")!=user || n(previous,"sku_id")!=line.skuId())throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            if(digest.equals(previous.get("request_digest"))){if(line.activityId()!=null && "RELEASED".equals(previous.get("status")))throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");return;}
            if("USED".equals(previous.get("status")) || request.sourcePaymentGroupId()==null || !request.sourcePaymentGroupId().equals(previous.get("payment_group_id")))throw ApiV1Exception.rejected("IDEMPOTENCY_CONFLICT");
            if("RESERVED".equals(previous.get("status")) && line.activityId()!=null && n(previous,"activity_id")==line.activityId() && n(previous,"quantity")==line.quantity() && n(previous,"unit_price_fee")==line.unitPriceFee()) {
                requireActive(line);jdbc.update("UPDATE morrow_marketing_activity_reservation SET payment_group_id=?,request_digest=?,updated_at=UTC_TIMESTAMP(3) WHERE order_item_id=?",request.paymentGroupId(),digest,line.orderItemId());
                event("retain-"+request.paymentGroupId()+"-"+line.orderItemId(),previous,"RETAIN",request.paymentGroupId());return;
            }
            release(previous,"replace-release-"+request.paymentGroupId()+"-"+line.orderItemId());
        }
        if(line.activityId()==null){if(previous!=null)jdbc.update("UPDATE morrow_marketing_activity_reservation SET payment_group_id=?,request_digest=?,status='RELEASED',updated_at=UTC_TIMESTAMP(3) WHERE order_item_id=?",request.paymentGroupId(),digest,line.orderItemId());return;}
        if(!enabled)throw ApiV1Exception.rejected("ACTIVITY_NOT_ACTIVE");
        var sku=requireActive(line);
        jdbc.update("INSERT IGNORE INTO morrow_marketing_activity_user_quota(activity_id,sku_id,user_id) VALUES(?,?,?)",line.activityId(),line.skuId(),user);
        jdbc.queryForMap("SELECT reserved_quantity,purchased_quantity FROM morrow_marketing_activity_user_quota WHERE activity_id=? AND sku_id=? AND user_id=? FOR UPDATE",line.activityId(),line.skuId(),user);
        if(jdbc.update("UPDATE morrow_marketing_activity_sku SET reserved_stock=reserved_stock+?,version=version+1 WHERE activity_id=? AND sku_id=? AND activity_stock>=reserved_stock+sold_stock+? AND version<2147483647",line.quantity(),line.activityId(),line.skuId(),line.quantity())!=1)throw ApiV1Exception.rejected("OUT_OF_STOCK");
        if(jdbc.update("UPDATE morrow_marketing_activity_user_quota SET reserved_quantity=reserved_quantity+? WHERE activity_id=? AND sku_id=? AND user_id=? AND reserved_quantity+purchased_quantity+?<=?",line.quantity(),line.activityId(),line.skuId(),user,line.quantity(),n(sku,"per_user_limit"))!=1)throw ApiV1Exception.rejected("PURCHASE_LIMIT");
        if(previous==null)jdbc.update("INSERT INTO morrow_marketing_activity_reservation(business_key,request_digest,user_id,payment_group_id,activity_id,sku_id,quantity,unit_price_fee,status,order_item_id) VALUES(?,?,?,?,?,?,?,?,'RESERVED',?)","order-item-"+line.orderItemId(),digest,user,request.paymentGroupId(),line.activityId(),line.skuId(),line.quantity(),line.unitPriceFee(),line.orderItemId());
        else jdbc.update("UPDATE morrow_marketing_activity_reservation SET request_digest=?,payment_group_id=?,activity_id=?,quantity=?,unit_price_fee=?,status='RESERVED',updated_at=UTC_TIMESTAMP(3) WHERE order_item_id=?",digest,request.paymentGroupId(),line.activityId(),line.quantity(),line.unitPriceFee(),line.orderItemId());
        var row=jdbc.queryForMap("SELECT * FROM morrow_marketing_activity_reservation WHERE order_item_id=?",line.orderItemId());event("reserve-"+request.paymentGroupId()+"-"+line.orderItemId(),row,"RESERVE",request.paymentGroupId());
    }
    private Map<String,Object> requireActive(ActivityReservationRequest.Line line){
        jdbc.queryForList("SELECT activity_id FROM morrow_marketing_activity WHERE activity_id=? FOR UPDATE",line.activityId());
        jdbc.queryForList("SELECT activity_id FROM morrow_marketing_activity_sku WHERE activity_id=? AND sku_id=? FOR UPDATE",line.activityId(),line.skuId());
        var rows=jdbc.queryForList("SELECT a.status,a.version AS activity_version,s.activity_price_fee,s.per_user_limit,DATE_FORMAT(a.starts_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS start_time,DATE_FORMAT(a.ends_at,'%Y-%m-%dT%H:%i:%s.%fZ') AS end_time FROM morrow_marketing_activity a JOIN morrow_marketing_activity_sku s ON s.activity_id=a.activity_id WHERE a.activity_id=? AND s.sku_id=?",line.activityId(),line.skuId());
        if(rows.isEmpty())throw ApiV1Exception.rejected("ACTIVITY_NOT_ACTIVE");var row=rows.get(0);Instant now=Instant.now();
        if(!Set.of("ACTIVE","SCHEDULED").contains(row.get("status").toString()) || Instant.parse(row.get("start_time").toString()).isAfter(now) || !Instant.parse(row.get("end_time").toString()).isAfter(now))throw ApiV1Exception.rejected("ACTIVITY_NOT_ACTIVE");
        if(n(row,"activity_version")!=line.activityVersion() || n(row,"activity_price_fee")!=line.unitPriceFee())throw ApiV1Exception.rejected("PRICE_CHANGED");return row;
    }
    @Transactional(rollbackFor=Exception.class) @GlobalLock(lockRetryTimes=0)
    public Map<String,Object> settle(ActivitySettlementRequest request,boolean consume){
        if(request==null || request.userId()==null || request.userId()<=0 || request.eventKey()==null || !request.eventKey().matches("[A-Za-z0-9:_-]{1,100}") || request.orderItemIds()==null || request.orderItemIds().size()>1000 || request.orderItemIds().stream().anyMatch(id->id==null || id<=0))throw ApiV1Exception.rejected("VALIDATION_FAILED");
        for(long item:request.orderItemIds().stream().distinct().sorted().toList()){
            var rows=jdbc.queryForList("SELECT * FROM morrow_marketing_activity_reservation WHERE order_item_id=? AND user_id=? FOR UPDATE",item,request.userId());if(rows.isEmpty())continue;var row=rows.get(0);
            if(!consume){release(row,"release-"+request.eventKey()+"-"+item);continue;}
            if("USED".equals(row.get("status")))continue;if(!"RESERVED".equals(row.get("status")))throw ApiV1Exception.rejected("ORDER_STATE_CONFLICT");
            int quantity=Math.toIntExact(n(row,"quantity"));
            if(jdbc.update("UPDATE morrow_marketing_activity_sku SET reserved_stock=reserved_stock-?,sold_stock=sold_stock+?,version=version+1 WHERE activity_id=? AND sku_id=? AND reserved_stock>=? AND version<2147483647",quantity,quantity,row.get("activity_id"),row.get("sku_id"),quantity)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            if(jdbc.update("UPDATE morrow_marketing_activity_user_quota SET reserved_quantity=reserved_quantity-?,purchased_quantity=purchased_quantity+? WHERE activity_id=? AND sku_id=? AND user_id=? AND reserved_quantity>=?",quantity,quantity,row.get("activity_id"),row.get("sku_id"),request.userId(),quantity)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            jdbc.update("UPDATE morrow_marketing_activity_reservation SET status='USED',updated_at=UTC_TIMESTAMP(3) WHERE reservation_id=? AND status='RESERVED'",row.get("reservation_id"));event("use-"+request.eventKey()+"-"+item,row,"USE",row.get("payment_group_id").toString());
        }
        return Map.of("status",consume?"USED":"RELEASED");
    }
    private void release(Map<String,Object> row,String key){
        if(!"RESERVED".equals(row.get("status")))return;long quantity=n(row,"quantity");
        if(jdbc.update("UPDATE morrow_marketing_activity_sku SET reserved_stock=reserved_stock-?,version=version+1 WHERE activity_id=? AND sku_id=? AND reserved_stock>=? AND version<2147483647",quantity,row.get("activity_id"),row.get("sku_id"),quantity)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        if(jdbc.update("UPDATE morrow_marketing_activity_user_quota SET reserved_quantity=reserved_quantity-? WHERE activity_id=? AND sku_id=? AND user_id=? AND reserved_quantity>=?",quantity,row.get("activity_id"),row.get("sku_id"),row.get("user_id"),quantity)!=1)throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        jdbc.update("UPDATE morrow_marketing_activity_reservation SET status='RELEASED',updated_at=UTC_TIMESTAMP(3) WHERE reservation_id=? AND status='RESERVED'",row.get("reservation_id"));event(key,row,"RELEASE",row.get("payment_group_id").toString());
    }
    private void event(String key,Map<String,Object> row,String type,String group){jdbc.update("INSERT IGNORE INTO morrow_activity_reservation_event(event_key,user_id,order_item_id,activity_id,sku_id,quantity,type,payment_group_id) VALUES(?,?,?,?,?,?,?,?)",key,row.get("user_id"),row.get("order_item_id"),row.get("activity_id"),row.get("sku_id"),row.get("quantity"),type,group);}
    private long n(Map<String,Object> row,String name){return ((Number)row.get(name)).longValue();}
    private boolean group(String value){return value!=null && value.matches("[A-Za-z0-9_-]{1,100}");}
    private String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception ex){throw new IllegalStateException(ex);}}
}
