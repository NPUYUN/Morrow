package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.*;

/** Requires an empty, disposable local MySQL 8 schema. Exercises the Spring transaction, without Seata TC. */
@EnabledIfEnvironmentVariable(named = "MORROW_TEST_REFUND_JDBC_URL", matches = ".+")
class PersistentTestRefundMySqlConcurrencyTest {
    private static final long FEE = 19900L;
    private RefundJdbc jdbc;
    private PersistentTestChannelService provider;

    @Test
    void concurrentCreationRetainsPaymentLimitAndStableRefundIdentity() throws Exception {
        String url = System.getenv("MORROW_TEST_REFUND_JDBC_URL");
        assertTrue(url.matches("jdbc:mysql://127[.]0[.]0[.]1:[1-9][0-9]{3,4}/morrow_settlement_lab_[0-9a-f]{10}"));
        int port = Integer.parseInt(url.substring(url.lastIndexOf(':') + 1, url.lastIndexOf('/')));
        assertTrue(port > 1024 && port <= 65535 && !List.of(3306, 13306, 13316).contains(port));
        var ds = new DriverManagerDataSource(url, System.getenv("MORROW_TEST_REFUND_DB_USER"),
                System.getenv("MORROW_TEST_REFUND_DB_PASSWORD"));
        jdbc = new RefundJdbc(ds);
        assertEquals(url.substring(url.lastIndexOf('/') + 1), jdbc.queryForObject("SELECT DATABASE()", String.class));
        assertEquals(port, jdbc.queryForObject("SELECT @@port", Integer.class));
        assertEquals("127.0.0.1", jdbc.queryForObject("SELECT @@bind_address", String.class));
        assertTrue(jdbc.queryForObject("SELECT VERSION()", String.class).startsWith("8."));
        assertEquals("REPEATABLE-READ", jdbc.queryForObject("SELECT @@transaction_isolation", String.class));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()", Integer.class));

        var target = new PersistentTestChannelService(jdbc);
        ReflectionTestUtils.setField(target, "adapter", "test");
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(new DataSourceTransactionManager(ds));
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(advice);
        provider = (PersistentTestChannelService) proxy.getProxy();

        String ddl = migration();
        createTable(ddl, "morrow_test_payment");
        try {
            createTable(ddl, "morrow_test_refund");
            try {
                long before = deadlocks();
                independentPayments(20);
                independentPayments(50);
                remainingAmountRace();
                replayAndMissingQuery();
                assertEquals(before, deadlocks(), "unexpected InnoDB deadlock");
                System.out.println("TEST_REFUND_MYSQL isolation=READ-COMMITTED independent=20+50 "
                        + "lastUnit=1/10 replay=10/10 missingQuery=readOnly deadlockDelta=0");
            } finally {
                jdbc.execute("DROP TABLE morrow_test_refund");
            }
        } finally {
            jdbc.execute("DROP TABLE morrow_test_payment");
        }
    }

    private static String migration() throws Exception {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path file = dir.resolve("database/migrations/20261211_balance_persistent_channels.sql");
            if (Files.isRegularFile(file)) return Files.readString(file);
        }
        throw new IllegalStateException("Missing persistent TEST channel migration");
    }

    private void createTable(String ddl, String table) {
        int start = ddl.indexOf("CREATE TABLE " + table + " (");
        assertTrue(start >= 0);
        jdbc.execute(ddl.substring(start, ddl.indexOf(';', start)));
    }

    private long deadlocks() {
        return jdbc.queryForObject("SELECT COUNT FROM information_schema.innodb_metrics WHERE name='lock_deadlocks'",
                Long.class);
    }

    private CheckoutPaymentAttempt paid(long user) {
        var attempt = new CheckoutPaymentAttempt();
        attempt.setUserId(user);
        attempt.setAttemptId(UUID.randomUUID().toString());
        attempt.setChannel("ALIPAY");
        attempt.setCurrency("CNY");
        attempt.setMode("TEST");
        attempt.setPayableFee(FEE);
        attempt.setPaidFee(FEE);
        attempt.setStatus("SUCCEEDED");
        jdbc.update("INSERT INTO morrow_test_payment(attempt_id,user_id,channel,amount_fee,currency,status,provider_no) "
                + "VALUES(?,?,'ALIPAY',?,'CNY','SUCCEEDED',?)", attempt.getAttemptId(), user, FEE, attempt.getAttemptId());
        return attempt;
    }

    private void independentPayments(int size) throws Exception {
        List<CheckoutPaymentAttempt> attempts = new ArrayList<>();
        for (int i = 0; i < size; i++) attempts.add(paid(size * 100L + i));
        int first = size * 100;
        jdbc.beforeInsert = new CyclicBarrier(size);
        try {
            List<String> ids = race(size, i -> provider.refund(attempts.get(i), String.valueOf(first + i),
                    FEE, "CNY", true).providerRefundNo());
            for (int i = 0; i < size; i++) assertEquals(String.valueOf(first + i), ids.get(i));
        } finally {
            jdbc.beforeInsert = null;
        }
        assertEquals(size, jdbc.queryForObject("""
                SELECT COUNT(*) FROM morrow_test_refund f JOIN morrow_test_payment p ON p.attempt_id=f.attempt_id
                WHERE p.user_id BETWEEN ? AND ? AND CAST(f.refund_id AS UNSIGNED)=p.user_id
                  AND f.status='PENDING' AND f.amount_fee=p.amount_fee AND f.version=1
                """, Integer.class, first, first + size - 1));
    }

    private void remainingAmountRace() throws Exception {
        var attempt = paid(9000);
        assertEquals("PENDING", provider.refund(attempt, "9000", FEE - 1, "CNY", true).status());
        var replies = race(10, i -> {
            try {
                return provider.refund(attempt, String.valueOf(9001 + i), 1, "CNY", true).status();
            } catch (ApiV1Exception ex) {
                return ex.getCode();
            }
        });
        assertEquals(1, replies.stream().filter("PENDING"::equals).count());
        assertEquals(9, replies.stream().filter("REFUND_EXCEEDS_PAID"::equals).count());
        assertEquals(FEE, jdbc.queryForObject("SELECT SUM(amount_fee) FROM morrow_test_refund WHERE attempt_id=?",
                Long.class, attempt.getAttemptId()));
    }

    private void replayAndMissingQuery() throws Exception {
        var attempt = paid(9999);
        assertEquals("UNKNOWN", provider.refund(attempt, "9999", FEE, "CNY", false).status());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM morrow_test_refund WHERE refund_id='9999'", Integer.class));
        var replies = race(10, i -> provider.refund(attempt, "9999", FEE, "CNY", true).providerRefundNo());
        assertTrue(replies.stream().allMatch("9999"::equals));
        assertEquals("IDEMPOTENCY_CONFLICT", assertThrows(ApiV1Exception.class,
                () -> provider.refund(attempt, "9999", FEE - 1, "CNY", true)).getCode());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM morrow_test_refund WHERE attempt_id=? "
                + "AND refund_id='9999' AND amount_fee=? AND version=1", Integer.class, attempt.getAttemptId(), FEE));
    }

    private static List<String> race(int n, IntFunction<String> job) throws Exception {
        var pool = Executors.newFixedThreadPool(n);
        var start = new CyclicBarrier(n);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await(20, TimeUnit.SECONDS);
                    return job.apply(index);
                }));
            }
            List<String> results = new ArrayList<>();
            for (var future : futures) results.add(future.get(45, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        }
    }

    private static final class RefundJdbc extends JdbcTemplate {
        volatile CyclicBarrier beforeInsert;

        RefundJdbc(DriverManagerDataSource ds) { super(ds); }

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            var rows = super.queryForList(sql, args);
            if (sql.contains("FROM morrow_test_payment WHERE attempt_id=")) {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                assertEquals("READ-COMMITTED", queryForObject("SELECT @@transaction_isolation", String.class));
            }
            // Force every independent payment to observe a missing key before the first insert.
            var gate = beforeInsert;
            if (gate != null && rows.isEmpty() && sql.contains("FROM morrow_test_refund WHERE refund_id=")) {
                try {
                    gate.await(20, TimeUnit.SECONDS);
                } catch (Exception ex) {
                    throw new AssertionError("missing refund lookup rendezvous failed", ex);
                }
            }
            return rows;
        }
    }
}
