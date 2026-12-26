package com.mall4j.cloud.order.service;

import io.seata.core.context.RootContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MerchantMessageOutboxTest {
    private JdbcTemplate jdbc;
    private MerchantMessageOutbox outbox;
    private String globalStatus = "Unknown";

    @BeforeEach
    void setUp() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:merchant-message-test;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE TABLE `order` (order_id BIGINT PRIMARY KEY,shop_id BIGINT NOT NULL,is_payed INT NOT NULL)");
        jdbc.execute("CREATE TABLE order_aftersale (aftersale_id BIGINT PRIMARY KEY,shop_id BIGINT NOT NULL,review_deadline TIMESTAMP)");
        jdbc.execute("CREATE TABLE order_aftersale_file (aftersale_id BIGINT NOT NULL,file_id BIGINT NOT NULL)");
        jdbc.execute("CREATE TABLE order_aftersale_event (event_id BIGINT PRIMARY KEY,aftersale_id BIGINT NOT NULL,code VARCHAR(48),title VARCHAR(120),content VARCHAR(500))");
        jdbc.execute("CREATE TABLE order_merchant_message (message_id BIGINT AUTO_INCREMENT PRIMARY KEY,event_key VARCHAR(160) UNIQUE,scope VARCHAR(16),source_id BIGINT,shop_id BIGINT,event_code VARCHAR(48),title VARCHAR(120),content TEXT,target_type VARCHAR(16),target_id BIGINT,witness_key VARCHAR(160),global_xid VARCHAR(128),visibility_status VARCHAR(24))");
        GlobalTransactionStatusResolver global = new GlobalTransactionStatusResolver() {
            @Override public String status(String xid) { return globalStatus; }
        };
        MessageCommitWitness witness = new MessageCommitWitness(jdbc) {
            @Override public boolean committed(String key, String xid) { return true; }
        };
        outbox = new MerchantMessageOutbox(jdbc, global, witness);
    }

    @AfterEach
    void clearTransactionContext() {
        RootContext.unbind();
    }

    @Test
    @Timeout(20)
    void paidCancellationIsVisibleOnceAndUnpaidCancellationIsIgnored() {
        jdbc.update("INSERT INTO `order` VALUES(101,77,1),(102,77,0),(103,88,1)");

        outbox.order(101, "CANCELLED");
        outbox.order(101, "CANCELLED");
        outbox.order(102, "CANCELLED");

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM order_merchant_message WHERE event_key=?", Integer.class,
                "merchant-order-101-paid-cancelled"));
        assertEquals("VISIBLE", jdbc.queryForObject("SELECT visibility_status FROM order_merchant_message WHERE event_key=?",
                String.class, "merchant-order-101-paid-cancelled"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM order_merchant_message WHERE shop_id=88", Integer.class));
    }

    @Test
    @Timeout(20)
    void aftersaleEventsUseStableKeysAndGlobalRollbackStaysHidden() {
        jdbc.update("INSERT INTO order_aftersale VALUES(501,77,TIMESTAMP '2026-12-29 12:30:00')");
        jdbc.update("INSERT INTO order_aftersale_file VALUES(501,2001)");
        jdbc.update("INSERT INTO order_aftersale_event VALUES(801,501,'APPLICATION_SUBMITTED','售后申请','待商家审核')");
        outbox.aftersale(801);
        outbox.aftersale(801);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM order_merchant_message WHERE event_key=?", Integer.class,
                "merchant-aftersale-event-801"));
        assertEquals("收到新的售后申请及凭证", jdbc.queryForObject("SELECT title FROM order_merchant_message WHERE event_key=?",
                String.class, "merchant-aftersale-event-801"));
        String content = messageContent(801);
        assertTrue(content.contains("售后单 501"));
        assertTrue(content.contains("2026-12-29 20:30（北京时间）"));
        assertTrue(content.contains("1 项售后凭证"));

        jdbc.update("INSERT INTO `order` VALUES(104,77,1)");
        RootContext.bind("xid-merchant-message-test");
        outbox.order(104, "CANCELLED");
        RootContext.unbind();
        globalStatus = "Rollbacked";
        outbox.resolveGlobalEvents();

        assertEquals("CANCELLED", jdbc.queryForObject("SELECT visibility_status FROM order_merchant_message WHERE event_key=?",
                String.class, "merchant-order-104-paid-cancelled"));
    }

    @Test
    void automaticApprovalKeepsTheEvidenceNoticeAndPickupEventsReachTheInbox() {
        jdbc.update("INSERT INTO order_aftersale VALUES(502,77,TIMESTAMP '2026-12-29 12:30:00')");
        jdbc.update("INSERT INTO order_aftersale_file VALUES(502,2002)");
        jdbc.update("INSERT INTO order_aftersale_event VALUES(802,502,'SEVEN_DAY_RETURN_AUTO_APPROVED','自动同意','等待寄回')," +
                "(803,502,'TEST_PICKUP_DELIVERED','退件已送达','等待商家验货')");

        outbox.aftersale(802);
        outbox.aftersale(803);

        assertTrue(messageContent(802).contains("1 项售后凭证"));
        assertFalse(messageContent(802).contains("前处理"));
        assertEquals("等待商家验货", messageContent(803));
    }

    private String messageContent(long eventId) {
        return jdbc.queryForObject("SELECT content FROM order_merchant_message WHERE event_key=?",
                String.class, "merchant-aftersale-event-" + eventId);
    }
}
