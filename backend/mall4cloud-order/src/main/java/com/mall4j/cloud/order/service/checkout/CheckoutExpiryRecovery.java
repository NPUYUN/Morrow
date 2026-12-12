package com.mall4j.cloud.order.service.checkout;

import com.mall4j.cloud.order.mapper.CheckoutMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.util.List;

/** Expiry uses the same fenced, globally transactional cancellation as a buyer.
 * The durable pending order rows remain the recovery queue when MQ retries end. */
@Service
public class CheckoutExpiryRecovery {
    private final JdbcTemplate jdbc;
    private final CheckoutMapper checkout;
    private final CheckoutReplacementService replacement;
    private long cursor;
    public CheckoutExpiryRecovery(JdbcTemplate jdbc,CheckoutMapper checkout,CheckoutReplacementService replacement) {
        this.jdbc=jdbc;this.checkout=checkout;this.replacement=replacement;
    }
    public void expire(List<Long> orderIds) {
        if(orderIds==null || orderIds.isEmpty())return;
        if(orderIds.size()>500 || orderIds.stream().anyMatch(id->id==null||id<=0))throw new IllegalArgumentException("Invalid expiry batch");
        for(Long id:orderIds.stream().distinct().sorted().toList()) {
            var rows=jdbc.queryForList("SELECT user_id,version,TIMESTAMPDIFF(SECOND,create_time,CURRENT_TIMESTAMP)>=1800 AS legacy_due FROM `order` WHERE order_id=? AND status=1 AND is_payed=0",id);
            if(rows.isEmpty())continue;
            var row=rows.get(0);long user=((Number)row.get("user_id")).longValue(),version=((Number)row.get("version")).longValue();
            var group=checkout.getPaymentGroupByOrder(id,user);
            if(group!=null) {
                if(group.getExpiresAtEpochMs()==null || group.getExpiresAtEpochMs()>System.currentTimeMillis())continue;
            } else {
                Object due=row.get("legacy_due");
                if(!(Boolean.TRUE.equals(due)||due instanceof Number number && number.intValue()==1))continue;
            }
            // UNKNOWN throws before any child cancellation or rights release.
            // Confirmed unpaid expiry closes all active children atomically.
            replacement.cancelAndRecompose(user,id,version);
        }
    }
    @Scheduled(fixedDelay=30000,initialDelay=30000)
    public void recoverDue() {
        var ids=jdbc.queryForList("SELECT o.order_id FROM `order` o LEFT JOIN checkout_payment_group_order g ON g.order_id=o.order_id AND g.active=1 LEFT JOIN checkout_payment_group p ON p.payment_group_id=g.payment_group_id WHERE o.order_id>? AND o.status=1 AND o.is_payed=0 AND ((p.payment_group_id IS NOT NULL AND p.expires_at_epoch_ms<=?) OR (p.payment_group_id IS NULL AND o.create_time<=DATE_SUB(CURRENT_TIMESTAMP,INTERVAL 30 MINUTE))) ORDER BY o.order_id LIMIT 50",Long.class,cursor,System.currentTimeMillis());
        if(ids.isEmpty()){cursor=0;return;}
        for(Long id:ids) {
            try { expire(List.of(id)); }
            catch(RuntimeException unresolved) { /* Leave the original durable order pending for the next pass. */ }
            cursor=id;
        }
    }
}
