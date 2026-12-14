package com.mall4j.cloud.order.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.beans.factory.annotation.Value;

@Component
public class TestPickupScheduler {
    private final JdbcTemplate jdbc; private final TestPickupService service;
    @Value("${morrow.pickup.test-enabled:false}") private boolean enabled;
    public TestPickupScheduler(JdbcTemplate jdbc,TestPickupService service) { this.jdbc=jdbc;this.service=service; }
    @Scheduled(fixedDelayString="${morrow.pickup.replay-ms:30000}")
    public void replay() {
        if(!enabled) return;
        var ids=jdbc.queryForList("SELECT p.aftersale_id FROM order_test_pickup p JOIN order_test_pickup_slot s ON s.slot_id=p.slot_id JOIN order_aftersale a ON a.aftersale_id=p.aftersale_id WHERE p.status='BOOKED' AND a.status='RETURNING' AND ((p.stage='CREATED' AND s.starts_at<=UTC_TIMESTAMP(3)) OR (p.stage='COLLECTED' AND DATE_ADD(s.starts_at,INTERVAL 1 HOUR)<=UTC_TIMESTAMP(3)) OR (p.stage='IN_TRANSIT' AND s.ends_at<=UTC_TIMESTAMP(3))) ORDER BY s.starts_at,p.appointment_id LIMIT 100",Long.class);
        for(long id:ids) try { service.replay(id); } catch(RuntimeException ex) { org.slf4j.LoggerFactory.getLogger(getClass()).warn("TEST pickup replay retained: {}",id); }
    }
}
