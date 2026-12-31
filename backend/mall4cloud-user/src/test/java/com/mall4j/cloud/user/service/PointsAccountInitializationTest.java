package com.mall4j.cloud.user.service;

import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Real local transactions plus an INSERT observation at the Seata-sensitive boundary. */
class PointsAccountInitializationTest {
    private ObservedJdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private PointsLedgerService points;

    @BeforeEach void database() {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        jdbc = new ObservedJdbcTemplate(source);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.execute("CREATE TABLE user(user_id BIGINT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE morrow_points_account(user_id BIGINT PRIMARY KEY,ledger_balance BIGINT DEFAULT 0,available_points BIGINT DEFAULT 0,reserved_points BIGINT DEFAULT 0,version BIGINT DEFAULT 1)");
        jdbc.execute("CREATE TABLE morrow_points_batch(batch_id BIGINT PRIMARY KEY,user_id BIGINT NOT NULL,available_points BIGINT NOT NULL,expires_at TIMESTAMP NOT NULL)");
        jdbc.update("INSERT INTO user(user_id) VALUES(1),(2)");
        points = new PointsLedgerService(jdbc, Clock.fixed(Instant.parse("2026-12-31T00:00:00Z"), ZoneOffset.UTC));
    }

    @Test void existingZeroAccountDoesNotIssueAnInsertAndSurvivesRollback() {
        seedAccount(1, 0, 0, 0, 7);
        assertThrows(ForcedRollback.class, () -> transactions.execute(status -> {
            assertEquals(0L, points.preview(1, 0, 19900).get("availablePoints"));
            assertEquals(0, jdbc.accountInserts.get());
            throw new ForcedRollback();
        }));
        assertAccount(1, 0, 0, 0, 7);
        assertEquals(0, jdbc.accountInserts.get());
    }

    @Test void existingNonzeroAccountKeepsBalancesReservationsAndVersionOnRollback() {
        seedAccount(1, 100, 70, 30, 9);
        assertThrows(ForcedRollback.class, () -> transactions.execute(status -> {
            assertEquals(70L, points.preview(1, 0, 19900).get("availablePoints"));
            assertEquals(0, jdbc.accountInserts.get());
            throw new ForcedRollback();
        }));
        assertAccount(1, 100, 70, 30, 9);
        assertEquals(0, jdbc.accountInserts.get());
    }

    @Test void newlyCreatedAccountRollsBackAndOriginalUserCanInitializeAgain() {
        assertThrows(ForcedRollback.class, () -> transactions.execute(status -> {
            assertEquals(0L, points.preview(1, 0, 19900).get("availablePoints"));
            assertEquals(1, jdbc.accountInserts.get());
            throw new ForcedRollback();
        }));
        assertEquals(0, accountCount(1));
        transactions.executeWithoutResult(status -> points.preview(1, 0, 19900));
        assertAccount(1, 0, 0, 0, 1);
        assertEquals(2, jdbc.accountInserts.get());
    }

    @Test void repeatedInitializationWritesOnlyOnceAndLeavesOtherUsersUntouched() {
        seedAccount(2, 150, 100, 50, 4);
        transactions.executeWithoutResult(status -> {
            points.preview(1, 0, 19900);
            points.preview(1, 0, 19900);
        });
        transactions.executeWithoutResult(status -> points.preview(1, 0, 19900));
        assertEquals(1, jdbc.accountInserts.get());
        assertAccount(1, 0, 0, 0, 1);
        assertAccount(2, 150, 100, 50, 4);
    }

    @Test void parentUserMustExistBeforeAnyAccountInsert() {
        for (long id : new long[]{0, -1, 99}) {
            var error = assertThrows(ApiV1Exception.class,
                    () -> transactions.execute(status -> points.preview(id, 0, 19900)));
            assertEquals("NOT_FOUND", error.getCode());
            assertEquals(0, accountCount(id));
        }
        assertEquals(0, jdbc.accountInserts.get());
    }

    @Test void racingFirstPreviewsCreateOneAccountUnderTheExistingParentRowLock() throws Exception {
        int clients = 8;
        var gate = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(clients);
        try {
            var results = new ArrayList<Future<Object>>();
            for (int i = 0; i < clients; i++) {
                results.add(pool.submit(() -> {
                    assertTrue(gate.await(10, TimeUnit.SECONDS));
                    return transactions.execute(status -> points.preview(1, 0, 19900).get("availablePoints"));
                }));
            }
            gate.countDown();
            for (var result : results) assertEquals(0L, result.get(20, TimeUnit.SECONDS));
            assertEquals(1, jdbc.accountInserts.get());
            assertAccount(1, 0, 0, 0, 1);
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    private void seedAccount(long userId, long balance, long available, long reserved, long version) {
        jdbc.update("INSERT INTO morrow_points_account(user_id,ledger_balance,available_points,reserved_points,version) VALUES(?,?,?,?,?)",
                userId, balance, available, reserved, version);
        jdbc.accountInserts.set(0);
    }

    private int accountCount(long userId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_account WHERE user_id=?", Integer.class, userId);
    }

    private void assertAccount(long userId, long balance, long available, long reserved, long version) {
        assertEquals(1, accountCount(userId));
        var row = jdbc.queryForMap("SELECT ledger_balance,available_points,reserved_points,version FROM morrow_points_account WHERE user_id=?", userId);
        assertEquals(balance, ((Number) row.get("ledger_balance")).longValue());
        assertEquals(available, ((Number) row.get("available_points")).longValue());
        assertEquals(reserved, ((Number) row.get("reserved_points")).longValue());
        assertEquals(version, ((Number) row.get("version")).longValue());
    }

    private static final class ForcedRollback extends RuntimeException { }

    private static final class ObservedJdbcTemplate extends JdbcTemplate {
        private final AtomicInteger accountInserts = new AtomicInteger();
        private ObservedJdbcTemplate(DataSource source) { super(source); }
        @Override public int update(String sql, Object... args) {
            String normalized = sql.trim().replaceAll("\\s+", " ").toUpperCase(java.util.Locale.ROOT);
            if (normalized.startsWith("INSERT") && normalized.contains("INTO MORROW_POINTS_ACCOUNT")) {
                accountInserts.incrementAndGet();
            }
            return super.update(sql, args);
        }
    }
}
