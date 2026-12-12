package com.mall4j.cloud.payment.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AftersaleRefundMapperSqlContractTest {
    @Test
    void refundReservationsUseTheAttemptRowLockAndCountBothRefundLedgers() throws Exception {
        Configuration configuration = new Configuration();
        parse(configuration, "mapper/CheckoutPaymentAttemptMapper.xml");
        parse(configuration, "mapper/AftersaleRefundMapper.xml");

        String lock = sql(configuration, CheckoutPaymentAttemptMapper.class, "lockByIdInternal", Map.of("attemptId", "attempt-1"));
        assertTrue(lock.contains("for update"));
        String reserved = sql(configuration, AftersaleRefundMapper.class, "sumReservedByAttempt", Map.of("attemptId", "attempt-1"));
        assertTrue(reserved.contains("checkout_aftersale_refund"));
        assertTrue(reserved.contains("checkout_refund_intent"));
        assertFalse(reserved.contains("status<>"), "Failed original refunds must keep their authorized amount reserved");
        String childReserved = sql(configuration, AftersaleRefundMapper.class, "sumReservedByOrder",
                Map.of("attemptId", "attempt-1", "orderId", 9001L));
        assertTrue(childReserved.contains("order_id=?"));
        assertFalse(childReserved.contains("status<>"));
        String recovery = sql(configuration, AftersaleRefundMapper.class, "listUnresolvedRefunds", Map.of("limit", 100));
        assertTrue(recovery.contains("'pending','processing','unknown'"));
        assertTrue(recovery.contains("order by update_time"));
    }

    @Test
    void shippingGuardSeesOrdinaryPendingRefundsAndOutboxPreservesPerRefundEventOrder() throws Exception {
        Configuration configuration = new Configuration();
        parse(configuration, "mapper/CheckoutPaymentAttemptMapper.xml");
        parse(configuration, "mapper/AftersaleRefundMapper.xml");

        String guard = sql(configuration, CheckoutPaymentAttemptMapper.class, "hasUnresolvedRefundIntent",
                Map.of("paymentGroupId", "group-1", "userId", 7001L));
        assertTrue(guard.contains("checkout_refund_intent"));
        assertTrue(guard.contains("checkout_aftersale_refund"));
        assertTrue(guard.contains("union all"));
        String outbox = sql(configuration, AftersaleRefundMapper.class, "listPendingOutbox", Map.of("limit", 100));
        assertTrue(outbox.contains("not exists"));
        assertTrue(outbox.contains("earlier.event_version"));
    }

    @Test
    void migrationUsesDedicatedUniqueBusinessIdentityAndPersistsTheAuthorizationSnapshot() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("database/migrations/20261202_payment_aftersale_refunds.sql"))) root = root.getParent();
        assertNotNull(root);
        String migration = Files.readString(root.resolve("database/migrations/20261202_payment_aftersale_refunds.sql"));
        assertTrue(migration.contains("UNIQUE KEY uk_aftersale_refund_business (business_key)"));
        assertTrue(migration.contains("authorization_snapshot_json LONGTEXT"));
        assertTrue(migration.contains("CREATE TABLE IF NOT EXISTS checkout_aftersale_refund_outbox"));
    }

    private void parse(Configuration configuration, String resource) throws Exception {
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input, resource);
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
    }

    private String sql(Configuration configuration, Class<?> mapper, String statement, Map<String, Object> params) {
        return configuration.getMappedStatement(mapper.getName() + "." + statement)
                .getBoundSql(params).getSql().toLowerCase(java.util.Locale.ROOT);
    }
}
