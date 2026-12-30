package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.multishop.dto.ActivityReservationRequest;
import com.mall4j.cloud.api.multishop.dto.ActivitySettlementRequest;
import com.mall4j.cloud.api.multishop.feign.ActivityTransactionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.app.CheckoutQuoteSnapshot;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

/** Binds the chosen R07 price to immutable order-item facts and the R19 obligation. */
@Service
public class CommercialSettlementService {
    private final JdbcTemplate jdbc;private final ActivityTransactionFeignClient activities;private final ObjectMapper json;
    public CommercialSettlementService(JdbcTemplate jdbc,ActivityTransactionFeignClient activities,ObjectMapper json){this.jdbc=jdbc;this.activities=activities;this.json=json;}
    @Transactional(rollbackFor=Exception.class)
    public void reserve(long user,String group,String source,CheckoutQuoteSnapshot snapshot,List<Long> orders){
        if(snapshot.shops().size()!=orders.size())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
        List<ActivityReservationRequest.Line> lines=new ArrayList<>();
        for(int i=0;i<orders.size();i++){
            long order=orders.get(i);var shop=snapshot.shops().get(i);
            var stored=jdbc.queryForList("SELECT order_item_id,sku_id,`count` FROM order_item WHERE order_id=? AND user_id=? FOR UPDATE",order,user);
            if(stored.size()!=shop.items().size())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            for(var item:shop.items()){
                var matches=stored.stream().filter(row->row.get("sku_id").toString().equals(item.skuId())).toList();if(matches.size()!=1 || ((Number)matches.get(0).get("count")).intValue()!=item.count())throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                long itemId=((Number)matches.get(0).get("order_item_id")).longValue();var fact=item.commercialPrice();
                if(fact!=null){
                    if(fact.effectivePriceFee()!=item.unitPriceFee() || !fact.skuId().equals(item.skuId()) || !fact.shopId().equals(shop.shopId()))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                    String encoded=encode(fact);
                    try {
                        // order_item is already locked and verified above. A missing row in this
                        // snapshot table is normal on first checkout; probing it with FOR UPDATE
                        // takes a PRIMARY gap lock under InnoDB REPEATABLE READ and can deadlock
                        // with another new order inserting into the same gap.
                        jdbc.update("INSERT INTO order_item_commercial_price(order_item_id,order_id,user_id,quote_id,price_json) VALUES(?,?,?,?,CAST(? AS JSON))",itemId,order,user,snapshot.quoteId(),encoded);
                    } catch (DuplicateKeyException existingKey) {
                        // Existing prices (including replacement of legacy items) are handled by
                        // a current read on the now-known primary key. The order_item lock above
                        // serializes updates for this item; no absent-key/range locking read is used.
                        var old=jdbc.queryForList("SELECT order_id,user_id,quote_id,CAST(price_json AS CHAR) AS price_json FROM order_item_commercial_price WHERE order_item_id=? FOR UPDATE",itemId);
                        if(old.size()!=1 || ((Number)old.get(0).get("order_id")).longValue()!=order
                                || ((Number)old.get(0).get("user_id")).longValue()!=user) {
                            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                        }
                        jdbc.update("INSERT IGNORE INTO order_item_commercial_price_history(quote_id,order_item_id,price_json) VALUES(?,?,CAST(? AS JSON))",old.get(0).get("quote_id"),itemId,old.get(0).get("price_json"));
                        if(jdbc.update("UPDATE order_item_commercial_price SET quote_id=?,price_json=CAST(? AS JSON) WHERE order_item_id=? AND order_id=? AND user_id=?",snapshot.quoteId(),encoded,itemId,order,user)!=1)
                            throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
                    }
                    jdbc.update("INSERT IGNORE INTO order_item_commercial_price_history(quote_id,order_item_id,price_json) VALUES(?,?,CAST(? AS JSON))",snapshot.quoteId(),itemId,encoded);
                }
                lines.add(new ActivityReservationRequest.Line(itemId,Long.valueOf(item.skuId()),fact==null || fact.activityId()==null?null:Long.valueOf(fact.activityId()),fact==null?null:fact.activityVersion(),item.count(),item.unitPriceFee()));
            }
        }
        var result=activities.reserve(new ActivityReservationRequest(user,group,source,lines));
        if(result==null || !result.isSuccess() || result.getData()==null || !"RESERVED".equals(result.getData().get("status")))throw ApiV1Exception.rejected(result!=null && Set.of("ACTIVITY_NOT_ACTIVE","PRICE_CHANGED","PURCHASE_LIMIT","OUT_OF_STOCK","IDEMPOTENCY_CONFLICT").contains(result.getCode())?result.getCode():"SERVICE_UNAVAILABLE");
    }
    public void consume(List<Long> orderIds){settle(orderIds,true,false);}
    public boolean hasActivity(List<Long> orderIds){if(orderIds==null || orderIds.isEmpty())return false;String marks=String.join(",",Collections.nCopies(orderIds.size(),"?"));return jdbc.queryForObject("SELECT COUNT(*) FROM order_item_commercial_price WHERE order_id IN ("+marks+") AND JSON_UNQUOTE(JSON_EXTRACT(price_json,'$.priceSource'))='ACTIVITY'",Long.class,orderIds.toArray())>0;}
    public void releaseClosed(List<Long> orderIds){settle(orderIds,false,true);}
    private void settle(List<Long> orderIds,boolean consume,boolean onlyClosed){
        if(orderIds==null || orderIds.isEmpty())return;
        String marks=String.join(",",Collections.nCopies(orderIds.size(),"?"));
        String query="SELECT i.order_item_id,i.user_id,o.order_id,o.version FROM order_item i JOIN `order` o ON o.order_id=i.order_id JOIN order_item_commercial_price p ON p.order_item_id=i.order_item_id WHERE o.order_id IN ("+marks+")"+(onlyClosed?" AND o.status=6 AND o.is_payed=0":" AND JSON_UNQUOTE(JSON_EXTRACT(p.price_json,'$.priceSource'))='ACTIVITY'")+" ORDER BY i.order_item_id";
        var rows=jdbc.queryForList(query,orderIds.toArray());Map<Long,List<Long>> byUser=new TreeMap<>();for(var row:rows)byUser.computeIfAbsent(((Number)row.get("user_id")).longValue(),x->new ArrayList<>()).add(((Number)row.get("order_item_id")).longValue());
        for(var entry:byUser.entrySet()){
            for(int start=0;start<entry.getValue().size();start+=500){var ids=entry.getValue().subList(start,Math.min(start+500,entry.getValue().size()));String event=(consume?"paid-":"closed-")+ids.get(0)+"-"+ids.get(ids.size()-1);
                var input=new ActivitySettlementRequest(entry.getKey(),event,ids);var response=consume?activities.consume(input):activities.release(input);
                if(response==null || !response.isSuccess() || response.getData()==null || !(consume?"USED":"RELEASED").equals(response.getData().get("status")))throw ApiV1Exception.rejected("SERVICE_UNAVAILABLE");
            }
        }
    }
    private String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception ex){throw new IllegalStateException("Cannot snapshot commercial price",ex);}}
}
