package com.mall4j.cloud.payment.service.checkout;
import org.h2.jdbcx.JdbcDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.Timestamp;
import java.time.*;
import java.util.UUID;
public class FinancialTestStore {
 final JdbcTemplate jdbc; final TransactionTemplate tx;
 FinancialTestStore() {
  JdbcDataSource ds=new JdbcDataSource();ds.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE;LOCK_TIMEOUT=10000");
  jdbc=new JdbcTemplate(ds);tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
  jdbc.execute("CREATE ALIAS IF NOT EXISTS UTC_TIMESTAMP FOR \"com.mall4j.cloud.payment.service.checkout.FinancialTestStore.utc\"");
  jdbc.execute("CREATE ALIAS IF NOT EXISTS DATE_FORMAT FOR \"com.mall4j.cloud.payment.service.checkout.FinancialTestStore.format\"");
  jdbc.execute("CREATE TABLE morrow_test_payment(attempt_id VARCHAR(80) PRIMARY KEY,user_id BIGINT,channel VARCHAR(16),amount_fee BIGINT,currency VARCHAR(3),status VARCHAR(16) DEFAULT 'PENDING',provider_no VARCHAR(36),version INT DEFAULT 1,paid_at TIMESTAMP,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
  jdbc.execute("CREATE TABLE morrow_test_refund(refund_id VARCHAR(128) PRIMARY KEY,attempt_id VARCHAR(80),amount_fee BIGINT,currency VARCHAR(3),status VARCHAR(16) DEFAULT 'PENDING',version INT DEFAULT 1,created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
  jdbc.execute("CREATE TABLE morrow_test_payment_event(business_key VARCHAR(160) PRIMARY KEY,request_hash VARCHAR(64),user_id BIGINT,resource_id VARCHAR(128),outcome VARCHAR(16))");
  jdbc.execute("CREATE TABLE morrow_balance_account(user_id BIGINT PRIMARY KEY,balance_fee BIGINT DEFAULT 0,reserved_fee BIGINT DEFAULT 0,version INT DEFAULT 1,CHECK(balance_fee>=0 AND reserved_fee>=0 AND balance_fee>=reserved_fee))");
  jdbc.execute("CREATE TABLE morrow_balance_hold(attempt_id VARCHAR(80) PRIMARY KEY,user_id BIGINT,payment_group_id VARCHAR(100),amount_fee BIGINT,status VARCHAR(16),refunded_fee BIGINT DEFAULT 0,proof_hash VARCHAR(64),paid_at TIMESTAMP)");
  jdbc.execute("CREATE TABLE morrow_balance_ledger(entry_id BIGINT AUTO_INCREMENT PRIMARY KEY,business_key VARCHAR(160) UNIQUE,user_id BIGINT,type VARCHAR(24),delta_fee BIGINT,reserved_delta BIGINT,balance_after_fee BIGINT,reserved_after_fee BIGINT,request_hash VARCHAR(64),actor_id BIGINT,reason VARCHAR(200),created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
  jdbc.execute("CREATE TABLE checkout_payment_fence(payment_group_id VARCHAR(100) PRIMARY KEY,user_id BIGINT,fence_state VARCHAR(16))");
  jdbc.execute("CREATE TABLE checkout_payment_attempt(attempt_id VARCHAR(80) PRIMARY KEY,user_id BIGINT,status VARCHAR(16))");
 }
 public static Timestamp utc(int ignored){return Timestamp.valueOf(LocalDateTime.now(ZoneOffset.UTC));}
 public static String format(Timestamp value,String ignored){return value==null?null:value.toLocalDateTime().toInstant(ZoneOffset.UTC).toString();}
}
