package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.dto.RefundResultEventDTO;
import com.mall4j.cloud.api.order.feign.OrderRefundFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.mapper.AftersaleRefundMapper;
import com.mall4j.cloud.payment.model.AftersaleRefundOutbox;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class RefundResultWakeupTest {
    @EnableTransactionManagement
    static class Transactions {}

    @Test void commitDeliversInOrderEvenWhenTimerAndDuplicateHintsRaceWithFirstRpc() throws Exception {
        var db = new FinancialTestStore();
        db.jdbc.execute("""
                CREATE TABLE checkout_aftersale_refund_outbox(
                    event_id VARCHAR(80) PRIMARY KEY, refund_id VARCHAR(19), event_version BIGINT,
                    payload_json VARCHAR(2000), status VARCHAR(16) DEFAULT 'PENDING',
                    next_attempt_time TIMESTAMP DEFAULT UTC_TIMESTAMP(3), create_time TIMESTAMP DEFAULT UTC_TIMESTAMP(3),
                    attempt_count INT, delivered_time TIMESTAMP, update_time TIMESTAMP)
                """);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(db.jdbc.getDataSource());
        factory.setMapperLocations(new ClassPathResource("mapper/AftersaleRefundMapper.xml"));
        var mapper = spy(new SqlSessionTemplate(factory.getObject()).getMapper(AftersaleRefundMapper.class));
        var client = mock(OrderRefundFeignClient.class);
        var json = new ObjectMapper().findAndRegisterModules();
        var versions = new CopyOnWriteArrayList<Long>();
        var first = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var caller = Thread.currentThread();
        when(client.receiveRefundResult(any())).thenAnswer(call -> {
            assertNotSame(caller, Thread.currentThread());
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            RefundResultEventDTO event = call.getArgument(0);
            versions.add(event.version());
            first.countDown();
            assertTrue(release.await(3, TimeUnit.SECONDS));
            return ServerResponseEntity.success(true);
        });
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(Transactions.class, AftersaleRefundOutboxPublisher.class);
            context.registerBean(AftersaleRefundMapper.class, () -> mapper);
            context.registerBean(OrderRefundFeignClient.class, () -> client);
            context.registerBean(ObjectMapper.class, () -> json);
            context.refresh();
            var publisher = context.getBean(AftersaleRefundOutboxPublisher.class);
            var rows = new java.util.ArrayList<AftersaleRefundOutbox>();
            for (long version = 1; version <= 2; version++) {
                var event = new RefundResultEventDTO("9301_e" + version, "a", "aftersale:99", "9301",
                        version == 1 ? "PROCESSING" : "SUCCEEDED", 125L, "CNY", "ALIPAY", "p",
                        version, Instant.now(), null);
                var row = new AftersaleRefundOutbox();
                row.setEventId(event.eventId());
                row.setRefundId(event.refundId());
                row.setEventVersion(version);
                row.setPayloadJson(json.writeValueAsString(event));
                rows.add(row);
            }
            // Retry the very same rows after rollback. The records and their wakeups
            // must share the transaction, including when multiple versions are queued.
            Runnable enqueue = () -> rows.forEach(row -> {
                assertEquals(1, mapper.insertOutbox(row));
                context.publishEvent(new AftersaleRefundLedger.ResultReady());
            });
            db.tx.executeWithoutResult(status -> {
                enqueue.run();
                status.setRollbackOnly();
            });
            assertEquals(0, db.jdbc.queryForObject("SELECT COUNT(*) FROM checkout_aftersale_refund_outbox", Integer.class));
            verify(mapper, after(100).never()).listPendingOutbox(anyInt());
            db.tx.executeWithoutResult(status -> {
                enqueue.run();
                verifyNoInteractions(client);
            });
            assertTrue(first.await(3, TimeUnit.SECONDS));
            for (int i = 0; i < 100; i++) publisher.recover();
            release.countDown();
            await().atMost(Duration.ofSeconds(3)).until(() -> db.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM checkout_aftersale_refund_outbox WHERE status='DELIVERED'", Integer.class) == 2);
            assertEquals(List.of(1L, 2L), versions);
        } finally {
            release.countDown();
        }
    }
}
