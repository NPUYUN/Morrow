package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PersistentTestChannelConcurrencyTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private PersistentTestChannelService provider;

    @BeforeEach
    void setUp() {
        Integer port = Integer.getInteger("morrow.test.refund.mysqlPort");
        if (port == null) {
            var db = new FinancialTestStore();
            jdbc = db.jdbc;
            tx = db.tx;
        } else {
            // Optional local MySQL fixture: provision only the three morrow_test_* tables from
            // 20261211_balance_persistent_channels.sql in a disposable morrow_test_provider schema.
            var ds = new DriverManagerDataSource("jdbc:mysql://127.0.0.1:" + port + "/morrow_test_provider",
                    "morrow_test", System.getenv("MORROW_TEST_PROVIDER_PASSWORD"));
            jdbc = new JdbcTemplate(ds);
            tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        }
        provider = new PersistentTestChannelService(jdbc);
        ReflectionTestUtils.setField(provider, "adapter", "test");
        ReflectionTestUtils.setField(provider, "controlEnabled", true);
    }

    private record Click(String refund, String key) {}

    private Click prepare() {
        var attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId(UUID.randomUUID().toString());
        attempt.setUserId(1L);
        attempt.setChannel("ALIPAY");
        attempt.setMode("TEST");
        attempt.setCurrency("CNY");
        attempt.setPayableFee(20400L);
        var click = new Click(UUID.randomUUID().toString(), UUID.randomUUID().toString());
        tx.executeWithoutResult(t -> {
            provider.create(attempt);
            provider.paymentControl(1, attempt.getAttemptId(),
                    JSON.valueToTree(Map.of("outcome", "SUCCEEDED", "version", 1)), click.key());
            provider.refund(attempt, click.refund(), 19900L, "CNY", true);
        });
        return click;
    }

    private Map<String, Object> control(Click click, long user, String outcome, int version) {
        return provider.refundControl(user, click.refund(),
                JSON.valueToTree(Map.of("outcome", outcome, "version", version)), click.key());
    }

    private List<Map<String, Object>> race(List<Click> clicks) throws Exception {
        var gate = new CyclicBarrier(clicks.size());
        var pool = Executors.newFixedThreadPool(clicks.size());
        List<Future<Map<String, Object>>> jobs = new ArrayList<>();
        try {
            for (Click click : clicks) {
                jobs.add(pool.submit(() -> {
                    try {
                        return tx.execute(t -> {
                            // Pin each InnoDB read view before either click commits, just as the
                            // ownership lookup can do before blocking behind another transaction.
                            jdbc.queryForObject("SELECT attempt_id FROM morrow_test_refund WHERE refund_id=?",
                                    String.class, click.refund());
                            try {
                                gate.await(10, TimeUnit.SECONDS);
                            } catch (Exception e) {
                                throw new AssertionError(e);
                            }
                            return control(click, 1, "SUCCEEDED", 1);
                        });
                    } catch (ApiV1Exception rejected) {
                        return Map.of("error", rejected.getCode());
                    }
                }));
            }
            List<Map<String, Object>> results = new ArrayList<>();
            for (var job : jobs) results.add(job.get(20, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void threeRefundsWithTwoConcurrentClicksEachCommitOneEventAndOneVersion() throws Exception {
        var a = prepare();
        var b = prepare();
        var c = prepare();
        var clicks = List.of(a, b, c, a, b, c);
        var replies = race(clicks);
        for (int i = 0; i < clicks.size(); i++) {
            var reply = replies.get(i);
            assertEquals("SUCCEEDED", reply.get("status"), replies::toString);
            assertEquals(clicks.get(i).refund(), reply.get("refundId"));
            assertEquals(2, reply.get("version"));
            assertEquals(19900L, reply.get("amountFee"));
            assertEquals("CNY", reply.get("currency"));
            assertEquals("TEST", reply.get("mode"));
        }
        for (var click : List.of(a, b, c)) {
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM morrow_test_payment_event WHERE resource_id=?", Integer.class, click.refund()));
            assertEquals(2, jdbc.queryForObject(
                    "SELECT version FROM morrow_test_refund WHERE refund_id=?", Integer.class, click.refund()));
        }
    }

    @Test
    void sameKeyOnDifferentRefundsCannotAuthorizeBoth() throws Exception {
        var a = prepare();
        var b = new Click(prepare().refund(), a.key());
        var replies = race(List.of(a, b));
        assertEquals(1, replies.stream().filter(r -> "SUCCEEDED".equals(r.get("status"))).count());
        assertEquals(1, replies.stream().filter(r -> "IDEMPOTENCY_CONFLICT".equals(r.get("error"))).count());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM morrow_test_refund "
                + "WHERE refund_id IN (?,?) AND status='PENDING' AND version=1", Integer.class, a.refund(), b.refund()));
    }

    @Test
    void onlyTheOriginalOwnerAndPayloadCanReplayAndRejectionsDoNotConsumeKeys() {
        var click = prepare();
        reject("NOT_FOUND", click, 2, "SUCCEEDED", 1);
        reject("VERSION_CONFLICT", click, 1, "SUCCEEDED", 2);
        var first = tx.execute(t -> control(click, 1, "SUCCEEDED", 1));
        reject("NOT_FOUND", click, 2, "SUCCEEDED", 1);
        reject("IDEMPOTENCY_CONFLICT", click, 1, "FAILED", 1);
        reject("IDEMPOTENCY_CONFLICT", click, 1, "SUCCEEDED", 2);
        var other = new Click(click.refund(), UUID.randomUUID().toString());
        reject("VERSION_CONFLICT", other, 1, "SUCCEEDED", 1);
        reject("ORDER_STATE_CONFLICT", other, 1, "FAILED", 2);
        assertEquals(first, tx.execute(t -> control(click, 1, "SUCCEEDED", 1)));
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM morrow_test_payment_event WHERE resource_id=?", Integer.class, click.refund()));
    }

    private void reject(String code, Click click, long user, String outcome, int version) {
        var rejected = assertThrows(ApiV1Exception.class,
                () -> tx.execute(t -> control(click, user, outcome, version)));
        assertEquals(code, rejected.getCode());
    }
}
