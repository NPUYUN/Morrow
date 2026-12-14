package com.mall4j.cloud.user.service;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.jdbc.core.JdbcTemplate;
import org.slf4j.LoggerFactory;

@Configuration
@EnableScheduling
public class ConsumerMessageScheduler {
    private final JdbcTemplate jdbc;
    private final ConsumerMessageService messages;
    public ConsumerMessageScheduler(JdbcTemplate jdbc,ConsumerMessageService messages) { this.jdbc=jdbc; this.messages=messages; }
    @Scheduled(fixedDelayString="${morrow.messages.expiry-scan-ms:60000}")
    public void expiryReminders() {
        var batches=jdbc.queryForList("SELECT o.user_id,o.batch_id FROM morrow_points_expiry_notice_outbox o JOIN morrow_points_batch b ON b.batch_id=o.batch_id AND b.user_id=o.user_id JOIN `user` u ON u.user_id=o.user_id AND u.status=1 WHERE o.status='PENDING' AND o.notify_at<=UTC_TIMESTAMP(3) AND (b.available_points>0 OR b.expires_at<=UTC_TIMESTAMP(3)) ORDER BY o.notify_at,o.outbox_id LIMIT 100");
        for(var batch:batches) try { messages.remindBatch(((Number)batch.get("user_id")).longValue(),((Number)batch.get("batch_id")).longValue()); }
        catch(RuntimeException ex) { LoggerFactory.getLogger(getClass()).warn("Points reminder retained for retry: batch {}",batch.get("batch_id")); }
    }
}
