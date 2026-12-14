package com.mall4j.cloud.auth.service;

import com.mall4j.cloud.api.auth.dto.PaymentAuthorizationRequest;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.auth.model.AuthAccount;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** A consumed authorization is not proof that the wallet's local transaction committed. */
public class PaymentCredentialRecoveryTest {
    private JdbcTemplate jdbc;
    private PaymentCredentialService credentials;

    @BeforeEach void setup() {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR \"com.mall4j.cloud.auth.service.PaymentCredentialRecoveryTest.utc\"");
        jdbc.execute("CREATE ALIAS DATE_FORMAT FOR \"com.mall4j.cloud.auth.service.PaymentCredentialRecoveryTest.format\"");
        jdbc.execute("CREATE TABLE consumer_payment_credential(user_id BIGINT PRIMARY KEY,password_hash VARCHAR(100),failed_attempts INT DEFAULT 0,locked_until TIMESTAMP,version INT DEFAULT 1)");
        jdbc.execute("CREATE TABLE consumer_payment_proof(proof_hash CHAR(64) PRIMARY KEY,user_id BIGINT,intent_id VARCHAR(80),amount_fee BIGINT,currency CHAR(3),credential_version INT,expires_at TIMESTAMP,consumed_at TIMESTAMP,UNIQUE(user_id,intent_id))");
        var encoder = new BCryptPasswordEncoder(4);
        jdbc.update("INSERT INTO consumer_payment_credential(user_id,password_hash) VALUES(7,?)", encoder.encode("WalletPass7!"));
        var accounts = mock(AuthAccountMapper.class);
        AuthAccount account = new AuthAccount(); account.setUserId(7L); account.setStatus(1);
        when(accounts.getByUserIdAndType(7L, 0)).thenReturn(account);
        credentials = new PaymentCredentialService(jdbc, encoder, mock(SmsCodeService.class), accounts,
                new DataSourceTransactionManager(source));
    }

    @Test void sameIntentRecoversAfterRemoteProofConsumeAndMissingWalletCommit() {
        var input = request("original-attempt", 880L);
        String originalProof = credentials.authorize(input);
        input.setProof(originalProof);
        assertTrue(credentials.consume(input));
        assertNotNull(jdbc.queryForObject("SELECT consumed_at FROM consumer_payment_proof", Timestamp.class));
        String recoveryProof = credentials.authorize(input);
        assertNotEquals(originalProof, recoveryProof);
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_payment_proof", Long.class));
        assertEquals("PAYMENT_PASSWORD_INVALID", assertThrows(ApiV1Exception.class, () -> credentials.consume(input)).getCode());
        input.setProof(recoveryProof);
        assertTrue(credentials.consume(input));
        assertTrue(credentials.consume(input)); // One proof can only authorize the same durable wallet intent.
    }

    @Test void consumedProofCannotBeReboundToAnotherAmountOrRecoveredWithoutThePassword() {
        var input = request("original-attempt", 880L); String proof = credentials.authorize(input);
        input.setProof(proof); assertTrue(credentials.consume(input));
        assertEquals("IDEMPOTENCY_CONFLICT", assertThrows(ApiV1Exception.class,
                () -> credentials.authorize(request("original-attempt", 881L))).getCode());
        var wrongPassword = request("original-attempt", 880L); wrongPassword.setPassword("WrongPass8!");
        assertEquals("PAYMENT_PASSWORD_INVALID", assertThrows(ApiV1Exception.class,
                () -> credentials.authorize(wrongPassword)).getCode());
        assertTrue(credentials.consume(input));
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_payment_proof", Long.class));
    }

    @Test void concurrentOriginalIntentRecoveryPreservesTheUniqueBinding() throws Exception {
        var original = request("original-attempt", 880L); original.setProof(credentials.authorize(original));
        assertTrue(credentials.consume(original));
        var start = new CountDownLatch(1); var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> { start.await(); return credentials.authorize(request("original-attempt", 880L)); });
            var second = pool.submit(() -> { start.await(); return credentials.authorize(request("original-attempt", 880L)); });
            start.countDown();
            String proofOne = first.get(15, TimeUnit.SECONDS), proofTwo = second.get(15, TimeUnit.SECONDS);
            assertNotEquals(proofOne, proofTwo);
            assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM consumer_payment_proof", Long.class));
            assertEquals(880L, jdbc.queryForObject("SELECT amount_fee FROM consumer_payment_proof", Long.class));
        } finally { pool.shutdownNow(); }
    }

    public static Timestamp utc(int ignored) { return Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC)); }
    public static String format(Timestamp value, String ignored) {
        return value == null ? null : value.toLocalDateTime().toInstant(ZoneOffset.UTC).toString();
    }
    private PaymentAuthorizationRequest request(String intent, long amount) {
        var input = new PaymentAuthorizationRequest(); input.setUserId(7L); input.setIntentId(intent);
        input.setAmountFee(amount); input.setCurrency("CNY"); input.setPassword("WalletPass7!"); return input;
    }
}
