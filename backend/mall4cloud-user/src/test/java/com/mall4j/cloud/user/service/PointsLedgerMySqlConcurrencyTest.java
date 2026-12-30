package com.mall4j.cloud.user.service;

import com.mall4j.cloud.api.user.dto.PointsRefundRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Opt-in MySQL 8 regression. It creates and drops only a uniquely named local test schema. */
class PointsLedgerMySqlConcurrencyTest {
    private static final Pattern LOCAL_URL = Pattern.compile("^jdbc:mysql://(127\\.0\\.0\\.1|localhost):([0-9]{2,5})/?(?:\\?.*)?$");
    private static final Instant NOW = Instant.parse("2026-12-29T08:00:00Z");
    private String schema;
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private PointsLedgerService points;

    @BeforeEach void connectToIsolatedLocalMysql() {
        String url=System.getenv("MORROW_POINTS_MYSQL_URL");
        assumeTrue(url!=null&&!url.isBlank(),"set MORROW_POINTS_MYSQL_URL to an isolated local MySQL 8 endpoint (e.g. 127.0.0.1:13316)");
        Matcher match=LOCAL_URL.matcher(url);
        assumeTrue(match.matches(),"MySQL test endpoint must be loopback; no shared or remote database is permitted");
        int port=Integer.parseInt(match.group(2));
        assumeTrue(port==13316,"MySQL concurrency test is restricted to the dedicated local port 13316");
        String host=match.group(1);
        String user=System.getenv().getOrDefault("MORROW_POINTS_MYSQL_USER","root");
        String password=System.getenv().getOrDefault("MORROW_POINTS_MYSQL_PASSWORD","");
        DriverManagerDataSource adminSource=new DriverManagerDataSource("jdbc:mysql://"+host+":"+port+"/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",user,password);
        admin=new JdbcTemplate(adminSource);
        schema="morrow_points_it_"+UUID.randomUUID().toString().replace("-","");
        admin.execute("CREATE DATABASE `"+schema+"` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        DriverManagerDataSource source=new DriverManagerDataSource("jdbc:mysql://"+host+":"+port+"/"+schema+"?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",user,password);
        jdbc=new JdbcTemplate(source);
        createSchema();
        tx=new TransactionTemplate(new DataSourceTransactionManager(source));
        points=new PointsLedgerService(jdbc,Clock.fixed(NOW,ZoneOffset.UTC));
        jdbc.update("INSERT INTO `user`(user_id) VALUES(1),(2),(3),(4)");
    }

    @AfterEach void dropOnlyOwnedSchema() {
        if(admin!=null&&schema!=null&&schema.matches("morrow_points_it_[a-f0-9]{32}"))
            admin.execute("DROP DATABASE IF EXISTS `"+schema+"`");
    }

    @Test void differentUsersCanReceiveTheirFirstPurchaseRewardAtOnce() throws Exception {
        var start=new CountDownLatch(1);
        var pool=Executors.newFixedThreadPool(4);
        try {
            var tasks=List.of(1L,2L,3L,4L).stream().map(user->pool.submit(()->{
                assertTrue(start.await(10,TimeUnit.SECONDS));
                return tx.execute(status->points.grant(user,"PURCHASE_REWARD","purchase-reward-first-"+user,37,"TEST reward",null));
            })).toList();
            start.countDown();
            for(var task:tasks)assertNotNull(task.get(20,TimeUnit.SECONDS));
            assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_batch WHERE grant_type='PURCHASE_REWARD'",Integer.class));
            assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_ledger WHERE entry_type='PURCHASE_REWARD'",Integer.class));
            assertEquals(148L,jdbc.queryForObject("SELECT SUM(available_points) FROM morrow_points_account",Long.class));
            assertEquals(0L,jdbc.queryForObject("SELECT SUM(reserved_points) FROM morrow_points_account",Long.class));
        } finally {pool.shutdownNow();}
    }

    @Test void rewardExpiryAndRefundForOneUserSerializeWithoutLostOrRepeatedLedgerEntries() throws Exception {
        tx.execute(status->points.grant(1,"PURCHASE_REWARD","purchase-reward-paid-group",100,"TEST reward",null));
        seedExpiredBatch(1,30,"expired-before-concurrency");
        jdbc.update("INSERT INTO morrow_points_reservation(user_id,business_key,payment_group_id,request_digest,points,points_fee,status,purpose) VALUES(1,'no-points-group','paid-group',REPEAT('a',64),0,0,'NOT_REQUIRED','PURCHASE')");
        PointsRefundRequest refund=new PointsRefundRequest(1L,"refund-intent","refund-id","paid-group",List.of(),10_000L,10_000L);

        var start=new CountDownLatch(1);
        var pool=Executors.newFixedThreadPool(3);
        try {
            var reward=pool.submit(()->{assertTrue(start.await(10,TimeUnit.SECONDS));return tx.execute(status->points.grant(1,"PURCHASE_REWARD","purchase-reward-concurrent",50,"TEST concurrent reward",null));});
            var expiry=pool.submit(()->{assertTrue(start.await(10,TimeUnit.SECONDS));return tx.execute(status->points.account(1));});
            var compensation=pool.submit(()->{assertTrue(start.await(10,TimeUnit.SECONDS));return tx.execute(status->points.applyRefund(refund));});
            start.countDown();
            assertNotNull(reward.get(20,TimeUnit.SECONDS));
            assertNotNull(expiry.get(20,TimeUnit.SECONDS));
            assertNotNull(compensation.get(20,TimeUnit.SECONDS));

            assertEquals(50L,jdbc.queryForObject("SELECT ledger_balance FROM morrow_points_account WHERE user_id=1",Long.class));
            assertEquals(50L,jdbc.queryForObject("SELECT available_points FROM morrow_points_account WHERE user_id=1",Long.class));
            assertEquals(0L,jdbc.queryForObject("SELECT reserved_points FROM morrow_points_account WHERE user_id=1",Long.class));
            assertEquals(0L,jdbc.queryForObject("SELECT available_points FROM morrow_points_batch WHERE business_key='expired-before-concurrency'",Long.class));
            assertEquals(0L,jdbc.queryForObject("SELECT available_points FROM morrow_points_batch WHERE business_key='purchase-reward-paid-group'",Long.class));
            assertEquals(50L,jdbc.queryForObject("SELECT available_points FROM morrow_points_batch WHERE business_key='purchase-reward-concurrent'",Long.class));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_ledger WHERE business_key=CONCAT('points-expiry-',(SELECT batch_id FROM morrow_points_batch WHERE business_key='expired-before-concurrency'))",Integer.class));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_ledger WHERE entry_type='REWARD_REVERSAL'",Integer.class));
            assertEquals("SUCCEEDED",jdbc.queryForObject("SELECT status FROM morrow_points_refund_operation WHERE business_key='refund-intent'",String.class));

            tx.execute(status->points.account(1));
            tx.execute(status->points.applyRefund(refund));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_ledger WHERE entry_type='REWARD_REVERSAL'",Integer.class));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_ledger WHERE business_key=CONCAT('points-expiry-',(SELECT batch_id FROM morrow_points_batch WHERE business_key='expired-before-concurrency'))",Integer.class));
            assertBatchTotals(1);
        } finally {pool.shutdownNow();}
    }

    @Test void rolledBackGrantCanRetrySameKeyAndConcurrentReplayCreditsOnlyOnce() throws Exception {
        assertThrows(IllegalStateException.class,()->tx.execute(status->{
            points.grant(1,"PURCHASE_REWARD","purchase-reward-retry",19,"TEST retry",null);
            throw new IllegalStateException("controlled rollback before commit");
        }));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_batch",Integer.class));

        var start=new CountDownLatch(1);
        var pool=Executors.newFixedThreadPool(2);
        try {
            var one=pool.submit(()->{assertTrue(start.await(10,TimeUnit.SECONDS));return tx.execute(status->points.grant(1,"PURCHASE_REWARD","purchase-reward-retry",19,"TEST retry",null));});
            var two=pool.submit(()->{assertTrue(start.await(10,TimeUnit.SECONDS));return tx.execute(status->points.grant(1,"PURCHASE_REWARD","purchase-reward-retry",19,"TEST retry",null));});
            start.countDown();
            assertNotNull(one.get(20,TimeUnit.SECONDS));
            assertNotNull(two.get(20,TimeUnit.SECONDS));
            assertEquals(19L,jdbc.queryForObject("SELECT ledger_balance FROM morrow_points_account WHERE user_id=1",Long.class));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_batch WHERE business_key='purchase-reward-retry'",Integer.class));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_ledger WHERE business_key='purchase-reward-retry'",Integer.class));
            assertBatchTotals(1);
        } finally {pool.shutdownNow();}
    }

    private void seedExpiredBatch(long user,long amount,String key) {
        jdbc.update("INSERT INTO morrow_points_account(user_id,ledger_balance,available_points,reserved_points) VALUES(?,?,?,0) ON DUPLICATE KEY UPDATE ledger_balance=ledger_balance+VALUES(ledger_balance),available_points=available_points+VALUES(available_points)",user,amount,amount);
        jdbc.update("INSERT INTO morrow_points_batch(user_id,grant_type,business_key,granted_points,available_points,reserved_points,consumed_points,expires_at) VALUES(?,'SIGN_IN',?,?,?,0,0,?)",user,key,amount,amount,NOW.minusSeconds(1));
        Long batch=jdbc.queryForObject("SELECT batch_id FROM morrow_points_batch WHERE business_key=?",Long.class,key);
        jdbc.update("INSERT INTO morrow_points_ledger(user_id,batch_id,entry_type,business_key,delta,balance_after,batch_expires_at,remark,created_at) VALUES(?,?,'SIGN_IN',?,?,?,?,'TEST expired lot',?)",user,batch,key,amount,amount,NOW.minusSeconds(1),NOW.minusSeconds(100));
    }

    private void assertBatchTotals(long user) {
        assertEquals(jdbc.queryForObject("SELECT COALESCE(SUM(available_points),0) FROM morrow_points_batch WHERE user_id=?",Long.class,user),
                jdbc.queryForObject("SELECT available_points FROM morrow_points_account WHERE user_id=?",Long.class,user));
        assertEquals(jdbc.queryForObject("SELECT COALESCE(SUM(reserved_points),0) FROM morrow_points_batch WHERE user_id=?",Long.class,user),
                jdbc.queryForObject("SELECT reserved_points FROM morrow_points_account WHERE user_id=?",Long.class,user));
        assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_points_batch WHERE user_id=? AND (available_points<0 OR reserved_points<0 OR consumed_points<0)",Long.class,user));
    }

    private void createSchema() {
        jdbc.execute("CREATE TABLE `user`(user_id BIGINT PRIMARY KEY)");
        jdbc.execute("CREATE TABLE morrow_points_account(user_id BIGINT PRIMARY KEY,ledger_balance BIGINT NOT NULL DEFAULT 0,available_points BIGINT NOT NULL DEFAULT 0,reserved_points BIGINT NOT NULL DEFAULT 0,version INT NOT NULL DEFAULT 1,updated_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE morrow_points_sign_in(sign_in_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,user_id BIGINT NOT NULL,beijing_date DATE NOT NULL,idempotency_key VARCHAR(128) NOT NULL,consecutive_days INT NOT NULL,reward_points INT NOT NULL,created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),UNIQUE KEY uk_date(user_id,beijing_date),UNIQUE KEY uk_key(user_id,idempotency_key)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE morrow_points_batch(batch_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,user_id BIGINT UNSIGNED NOT NULL,grant_type VARCHAR(32) NOT NULL,business_key VARCHAR(128) NOT NULL,granted_points BIGINT NOT NULL,available_points BIGINT NOT NULL,reserved_points BIGINT NOT NULL DEFAULT 0,consumed_points BIGINT NOT NULL DEFAULT 0,expires_at DATETIME(3) NOT NULL,created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3),UNIQUE KEY uk_source(user_id,grant_type,business_key),KEY idx_morrow_points_batch_expiry(user_id,expires_at,batch_id)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE morrow_points_ledger(ledger_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,user_id BIGINT UNSIGNED NOT NULL,batch_id BIGINT UNSIGNED NULL,entry_type VARCHAR(32) NOT NULL,business_key VARCHAR(128) NOT NULL UNIQUE,delta BIGINT NOT NULL,balance_after BIGINT NOT NULL,batch_expires_at DATETIME(3),remark VARCHAR(500) NOT NULL DEFAULT '',created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE morrow_points_expiry_notice_outbox(outbox_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,user_id BIGINT UNSIGNED NOT NULL,batch_id BIGINT UNSIGNED NOT NULL,notice_key VARCHAR(128) NOT NULL UNIQUE,points BIGINT NOT NULL,expires_at DATETIME(3) NOT NULL,notify_at DATETIME(3) NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'PENDING') ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE morrow_points_reservation(reservation_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,user_id BIGINT NOT NULL,business_key VARCHAR(128) NOT NULL UNIQUE,payment_group_id VARCHAR(100) NOT NULL,request_digest CHAR(64) NOT NULL,points BIGINT NOT NULL,points_fee BIGINT NOT NULL,status VARCHAR(16) NOT NULL,purpose VARCHAR(24) NOT NULL DEFAULT 'PURCHASE',UNIQUE KEY uk_group(user_id,payment_group_id)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE morrow_points_reservation_batch(reservation_id BIGINT NOT NULL,batch_id BIGINT NOT NULL,order_item_id BIGINT NOT NULL,points BIGINT NOT NULL,PRIMARY KEY(reservation_id,batch_id,order_item_id)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE morrow_points_refund_operation(business_key VARCHAR(80) PRIMARY KEY,refund_id VARCHAR(80) NOT NULL UNIQUE,user_id BIGINT NOT NULL,payment_group_id VARCHAR(100) NOT NULL,request_digest CHAR(64) NOT NULL,status VARCHAR(16) NOT NULL,returned_points BIGINT NOT NULL DEFAULT 0,expired_points BIGINT NOT NULL DEFAULT 0,reversed_reward_points BIGINT NOT NULL DEFAULT 0,reward_debit_points BIGINT NOT NULL DEFAULT 0,expired_reward_points BIGINT NOT NULL DEFAULT 0,created_at DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE morrow_points_refund_group(user_id BIGINT NOT NULL,payment_group_id VARCHAR(100) NOT NULL,original_paid_goods_fee BIGINT NOT NULL,refunded_goods_fee BIGINT NOT NULL DEFAULT 0,reversed_reward_points BIGINT NOT NULL DEFAULT 0,expired_reward_points BIGINT NOT NULL DEFAULT 0,PRIMARY KEY(user_id,payment_group_id)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE morrow_points_refund_batch(reservation_id BIGINT NOT NULL,batch_id BIGINT NOT NULL,order_item_id BIGINT NOT NULL,refunded_points BIGINT NOT NULL DEFAULT 0,PRIMARY KEY(reservation_id,batch_id,order_item_id)) ENGINE=InnoDB");
    }
}
