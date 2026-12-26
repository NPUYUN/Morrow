package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.user.dto.ConsumerMessageEvent;
import com.mall4j.cloud.api.user.feign.ConsumerMessageFeignClient;
import io.seata.core.context.RootContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.Objects;

/** Business facts and their delivery intent commit together. Unknown delivery retries the same event. */
@Service
public class ConsumerMessageOutbox {
    private static final Logger logger = LoggerFactory.getLogger(ConsumerMessageOutbox.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final ConsumerMessageFeignClient user;
    private final GlobalTransactionStatusResolver global;
    private final MessageCommitWitness witness;
    private final MerchantMessageOutbox merchantMessages;
    public ConsumerMessageOutbox(JdbcTemplate jdbc,ObjectMapper json,ConsumerMessageFeignClient user,
                                 GlobalTransactionStatusResolver global,MessageCommitWitness witness,
                                 MerchantMessageOutbox merchantMessages) {
        this.jdbc=jdbc; this.json=json; this.user=user; this.global=global; this.witness=witness;
        this.merchantMessages=merchantMessages;
    }
    @Transactional
    public void aftersale(long eventId) {
        var event=jdbc.queryForObject("SELECT e.event_id,a.user_id,e.title,e.content,a.aftersale_id,e.create_time FROM order_aftersale_event e JOIN order_aftersale a ON a.aftersale_id=e.aftersale_id WHERE e.event_id=?",
                (rs,n)->new ConsumerMessageEvent("aftersale-event-"+rs.getLong(1),rs.getLong(2),"AFTERSALE",rs.getString(3),
                        rs.getString(4)==null || rs.getString(4).isBlank()?rs.getString(3):rs.getString(4),"AFTERSALE",Long.toString(rs.getLong(5)),rs.getObject(6,java.time.LocalDateTime.class).toInstant(java.time.ZoneOffset.UTC).toString()),eventId);
        enqueue(Objects.requireNonNull(event));
        merchantMessages.aftersale(eventId);
    }
    @Transactional
    public void order(long orderId,String kind) {
        if(!java.util.Set.of("PAID","SHIPPED","RECEIVED","CANCELLED").contains(kind)) throw new IllegalArgumentException("Unsupported order event");
        String column=switch(kind) {case "PAID"->"pay_time";case "SHIPPED"->"delivery_time";case "RECEIVED"->"finally_time";default->"cancel_time";};
        String title=switch(kind) {case "PAID"->"订单支付成功";case "SHIPPED"->"订单已发货";case "RECEIVED"->"订单已收货";default->"订单已取消";};
        var events=jdbc.query("SELECT user_id,"+column+",EXISTS(SELECT 1 FROM order_shipment s WHERE s.order_id=o.order_id AND s.mode='TEST') AS test_shipment FROM `order` o WHERE order_id=? AND "+column+" IS NOT NULL",
                (rs,n)->new ConsumerMessageEvent("order-"+orderId+"-"+kind,rs.getLong(1),"ORDER",("SHIPPED".equals(kind) && rs.getBoolean(3)?"TEST ":"")+title,"订单 "+orderId+"："+("SHIPPED".equals(kind) && rs.getBoolean(3)?"TEST ":"")+title,"ORDER",Long.toString(orderId),rs.getObject(2,java.time.LocalDateTime.class).toInstant(java.time.ZoneOffset.UTC).toString()),orderId);
        events.forEach(this::enqueue);
        if ("CANCELLED".equals(kind)) merchantMessages.order(orderId, kind);
    }
    private void enqueue(ConsumerMessageEvent event) {
        try {
            String xid=RootContext.getXID();
            jdbc.update("INSERT IGNORE INTO order_consumer_message_outbox(event_key,payload_json,status,global_xid) VALUES(?,CAST(? AS JSON),?,?)",
                    event.eventKey(),json.writeValueAsString(event),xid==null?"PENDING":"PENDING_GLOBAL",xid);
        } catch(java.io.IOException ex) { throw new IllegalStateException("Cannot persist message event",ex); }
    }
    @Scheduled(fixedDelayString="${morrow.messages.dispatch-ms:5000}")
    public void dispatch() {
        // Resolve merchant visibility first; the existing consumer outbox is the
        // transaction witness while Seata has finished but its branch is not yet observed.
        try {
            merchantMessages.resolveGlobalEvents();
        } catch (RuntimeException failure) {
            logger.warn("Merchant message visibility recovery failed; consumer message dispatch will continue", failure);
        }
        for(var row:jdbc.queryForList("SELECT event_key,global_xid FROM order_consumer_message_outbox WHERE status='PENDING_GLOBAL' AND next_attempt_at<=UTC_TIMESTAMP(3) ORDER BY next_attempt_at LIMIT 30")) {
            String key=row.get("event_key").toString(),xid=row.get("global_xid").toString();
            String next="PENDING_GLOBAL";
            try { String status=global.status(xid);
                if("Committed".equals(status) || ("Finished".equals(status) && witness.committed(key,xid))) next="PENDING";
                else if("Rollbacked".equals(status) || "TimeoutRollbacked".equals(status)) next="CANCELLED";
            } catch(RuntimeException unknown) { /* Retain the global gate until there is proof. */ }
            jdbc.update("UPDATE order_consumer_message_outbox SET status=?,next_attempt_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 MINUTE) WHERE event_key=? AND status='PENDING_GLOBAL'",next,key);
        }
        for(var row:jdbc.queryForList("SELECT event_key,CAST(payload_json AS CHAR) AS payload FROM order_consumer_message_outbox WHERE status IN ('PENDING','UNKNOWN') AND next_attempt_at<=UTC_TIMESTAMP(3) ORDER BY next_attempt_at LIMIT 30")) {
            String key=row.get("event_key").toString();
            // An atomic lease limits concurrent senders; the destination deduplicates even after lease expiry.
            if(jdbc.update("UPDATE order_consumer_message_outbox SET status='UNKNOWN',attempts=LEAST(attempts+1,2147483647),next_attempt_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 MINUTE) WHERE event_key=? AND status IN ('PENDING','UNKNOWN') AND next_attempt_at<=UTC_TIMESTAMP(3)",key)!=1) continue;
            try {
                var response=user.accept(json.readValue(row.get("payload").toString(),ConsumerMessageEvent.class));
                if(response!=null && response.isSuccess() && response.getData()!=null && response.getData().matches("[1-9][0-9]{0,18}"))
                    jdbc.update("UPDATE order_consumer_message_outbox SET status='DELIVERED',delivered_at=UTC_TIMESTAMP(3) WHERE event_key=? AND status='UNKNOWN'",key);
            } catch(Exception unknown) { /* Same payload and event key remain durable for retry. */ }
        }
    }
}
