package com.mall4j.cloud.multishop.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponLine;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponQuoteRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponReservationRequest;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Exercises real SQL transactions and unique constraints; only the two MySQL
 * JSON/timestamp expressions are adapted to an H2 VARCHAR test representation. */
class MarketingCouponServiceTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PUBLISH = "publish-test-key-0001";
    private static final String CLAIM = "claim-test-key-00001";
    private JdbcTemplate jdbc;
    private MarketingCouponService service;
    private TransactionTemplate transaction;

    @BeforeEach void setup() {
        DataSource source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        jdbc = new JdbcTemplate(source) {
            @Override public int update(String sql, Object... args) {
                return super.update(dialect(sql), args);
            }
            @Override public List<Map<String,Object>> queryForList(String sql,Object... args) {
                return super.queryForList(dialect(sql),args);
            }
            private String dialect(String sql) {return sql.replace("CAST(? AS JSON)", "?").replace("UTC_TIMESTAMP(3)", "CURRENT_TIMESTAMP");}
        };
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.execute("CREATE TABLE morrow_marketing_coupon(coupon_id BIGINT PRIMARY KEY, owner_scope VARCHAR(12),shop_id BIGINT,name VARCHAR(100),threshold_fee BIGINT,discount_fee BIGINT,total_quantity INT,claimed_quantity INT,per_user_limit INT,starts_at TIMESTAMP,expires_at TIMESTAMP,eligible_spu_ids_json VARCHAR(40000),status VARCHAR(16),version INT,created_by BIGINT,updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE morrow_marketing_coupon_instance(coupon_instance_id BIGINT PRIMARY KEY,coupon_id BIGINT,user_id BIGINT,claim_idempotency_key VARCHAR(128),coupon_snapshot_json VARCHAR(40000),status VARCHAR(16),reserved_trade_id VARCHAR(100),used_at TIMESTAMP,version INT DEFAULT 1,claimed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,UNIQUE(user_id,claim_idempotency_key))");
        jdbc.execute("CREATE TABLE morrow_marketing_coupon_reservation(reservation_id BIGINT AUTO_INCREMENT PRIMARY KEY,business_key VARCHAR(128) UNIQUE,request_digest VARCHAR(64),user_id BIGINT,payment_group_id VARCHAR(100),coupon_instance_id BIGINT,discount_fee BIGINT,status VARCHAR(16),UNIQUE(payment_group_id,coupon_instance_id))");
        jdbc.execute("CREATE TABLE morrow_marketing_coupon_ledger(ledger_id BIGINT AUTO_INCREMENT PRIMARY KEY,event_key VARCHAR(128) UNIQUE,coupon_instance_id BIGINT,user_id BIGINT,entry_type VARCHAR(16),payment_group_id VARCHAR(100))");
        jdbc.execute("CREATE TABLE morrow_marketing_idempotent_operation(operation_id BIGINT AUTO_INCREMENT PRIMARY KEY,business_key VARCHAR(128) UNIQUE,request_digest VARCHAR(64),action VARCHAR(24),resource_id BIGINT,actor_id BIGINT,request_json VARCHAR(40000),response_json VARCHAR(40000))");
        SegmentFeignClient leaf = mock(SegmentFeignClient.class);
        AtomicLong ids = new AtomicLong(1000);
        when(leaf.getSegmentId(anyString())).thenAnswer(call -> ServerResponseEntity.success(ids.incrementAndGet()));
        service = new MarketingCouponService(jdbc, JSON, leaf);
    }

    @Test void concurrentClaimReplayCreatesOneInstanceAndOneLedgerEvent() throws Exception {
        long coupon = offer(10);
        List<Map<String,Object>> results = concurrent(4, () -> tx(() -> service.claim(coupon, 101, CLAIM)));
        assertEquals(1, results.stream().map(row -> row.get("couponInstanceId")).distinct().count());
        assertEquals(1, count("morrow_marketing_coupon_instance"));
        assertEquals(1, count("morrow_marketing_coupon_ledger"));
        assertEquals(1L, jdbc.queryForObject("SELECT claimed_quantity FROM morrow_marketing_coupon", Long.class));
    }

    @Test void twoUsersCompetingForLastCouponCannotOversell() throws Exception {
        long coupon = offer(1);
        AtomicLong users = new AtomicLong(100);
        List<Boolean> results = concurrent(2, () -> {
            long user = users.incrementAndGet();
            try { tx(() -> service.claim(coupon, user, CLAIM)); return true; }
            catch (ApiV1Exception rejected) { return false; }
        });
        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        assertEquals(1, count("morrow_marketing_coupon_instance"));
    }

    @Test void claimKeyCannotBeReboundToAnotherCoupon() {
        long first = offer(3), second = offer(3);
        tx(() -> service.claim(first,101,CLAIM));
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.claim(second,101,CLAIM)));
        assertEquals(1, count("morrow_marketing_coupon_instance"));
    }

    @Test void concurrentPublishWithOriginalVersionAndKeyReplaysOnce() throws Exception {
        long coupon = create(10);
        List<Map<String,Object>> result = concurrent(4,
                () -> tx(() -> service.publish("SHOP",1L,11,coupon,1,PUBLISH)));
        assertTrue(result.stream().allMatch(row -> ((Number)row.get("version")).longValue()==2));
        assertEquals(1, count("morrow_marketing_idempotent_operation"));
    }

    @Test void publishedTermsCannotBeRewrittenAndDisableRequiresLatestVersion() {
        long coupon = offer(5);
        ObjectNode edit = definition(5);edit.put("couponId",Long.toString(coupon));edit.put("version",2);
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.update("SHOP",1L,11,edit)));
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.disable("SHOP",1L,11,coupon,1,"stop","disable-test-key-0001")));
        assertEquals("ACTIVE",service.detail("SHOP",1L,coupon).get("status"));
        tx(() -> service.disable("SHOP",1L,11,coupon,2,"stop","disable-test-key-0001"));
        assertEquals(3L, ((Number)tx(() -> service.disable("SHOP",1L,11,coupon,2,"stop","disable-test-key-0001")).get("version")).longValue());
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.disable("SHOP",1L,12,coupon,2,"stop","disable-test-key-0001")));
    }

    @Test void otherShopCannotReadOrChangeCoupon() {
        long coupon = offer(5);
        assertThrows(ApiV1Exception.class, () -> service.detail("SHOP",2L,coupon));
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.disable("SHOP",2L,11,coupon,2,"stop","disable-test-key-0001")));
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.publish("PLATFORM",null,11,coupon,2,PUBLISH)));
    }

    @Test void reserveReplayWorksAfterPaidAndNewIntentCannotReuseInstance() {
        long instance = claim(offer(5));
        MarketingCouponReservationRequest request = reservation(instance,"group-1",25,100,1);
        assertEquals("RESERVED",tx(() -> service.reserve(request)).get("status"));
        assertEquals("RESERVED",tx(() -> service.reserve(request)).get("status"));
        tx(() -> service.confirmPaid(101,"group-1","paid-1"));
        assertEquals("USED",tx(() -> service.reserve(request)).get("status"));
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.reserve(reservation(instance,"group-2",25,100,1))));
        assertEquals(1, count("morrow_marketing_coupon_reservation"));
        assertEquals(3, count("morrow_marketing_coupon_ledger"));
    }

    @Test void reserveRejectsForgedDiscountThresholdAndCrossShopFacts() {
        long instance = claim(offer(5));
        for (MarketingCouponReservationRequest request : List.of(reservation(instance,"wrong-fee",26,100,1),
                reservation(instance,"below-threshold",25,20,1),reservation(instance,"other-shop",25,100,2))) {
            assertThrows(ApiV1Exception.class, () -> tx(() -> service.reserve(request)));
        }
        assertEquals(0, count("morrow_marketing_coupon_reservation"));
        assertEquals("AVAILABLE",jdbc.queryForObject("SELECT status FROM morrow_marketing_coupon_instance",String.class));
    }

    @Test void concurrentReservationReplaysOnceAndConflictingBodyCannotReplaceIt() throws Exception {
        long instance = claim(offer(5));
        MarketingCouponReservationRequest request = reservation(instance,"group-1",25,100,1);
        assertTrue(concurrent(4, () -> tx(() -> service.reserve(request))).stream()
                .allMatch(result -> "RESERVED".equals(result.get("status"))));
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.reserve(reservation(instance,"group-1",24,100,1))));
        assertEquals(1, count("morrow_marketing_coupon_reservation"));
        assertEquals(2, count("morrow_marketing_coupon_ledger"));
    }

    @Test void disableDoesNotDestroyClaimedTermsOrReservedLifecycle() {
        long coupon=offer(5), instance=claim(coupon);
        tx(() -> service.reserve(reservation(instance,"group-1",25,100,1)));
        tx(() -> service.disable("SHOP",1L,11,coupon,2,"stop","disable-test-key-0001"));
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.claim(coupon,102,CLAIM)));
        assertEquals("USED",tx(() -> service.confirmPaid(101,"group-1","paid-1")).get("status"));
        assertEquals(0, tx(() -> service.confirmPaid(101,"group-1","paid-2")).get("count"));
        Map<String,Object> mine = tx(() -> service.mine(101,1,20,"USED"));
        Map<?,?> current = (Map<?,?>)((List<?>)mine.get("list")).get(0);
        assertEquals("group-1",current.get("reservedTradeId"));
        assertNotNull(current.get("usedAt"));
    }

    @Test void releaseAfterDisableAllowsOriginalClaimToBeUsedByAnotherGroup() {
        long coupon=offer(5), instance=claim(coupon);
        tx(() -> service.reserve(reservation(instance,"group-1",25,100,1)));
        tx(() -> service.disable("SHOP",1L,11,coupon,2,"stop","disable-test-key-0001"));
        assertEquals("RELEASED",tx(() -> service.releaseUnpaid(101,"group-1","unpaid-1")).get("status"));
        assertEquals("RESERVED",tx(() -> service.reserve(reservation(instance,"group-2",25,100,1))).get("status"));
        assertEquals("RELEASED",tx(() -> service.releaseUnpaid(101,"group-1","unpaid-2")).get("status"));
        assertEquals("group-2",jdbc.queryForObject("SELECT reserved_trade_id FROM morrow_marketing_coupon_instance",String.class));
    }

    @Test void inconsistentInstanceStateCannotProduceSuccessfulReservationSettlement() {
        long instance=claim(offer(5));tx(() -> service.reserve(reservation(instance,"group-1",25,100,1)));
        jdbc.update("UPDATE morrow_marketing_coupon_instance SET status='USED'");
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.confirmPaid(101,"group-1","paid-1")));
        assertEquals("RESERVED",jdbc.queryForObject("SELECT status FROM morrow_marketing_coupon_reservation",String.class));
        assertEquals("NOT_FOUND",tx(() -> service.confirmPaid(101,"missing-group","paid-missing")).get("status"));
    }

    private long create(int quantity) {return Long.parseLong(tx(() -> service.create("SHOP",1L,11,definition(quantity))).get("couponId").toString());}
    private long offer(int quantity) {long id=create(quantity);tx(() -> service.publish("SHOP",1L,11,id,1,PUBLISH));return id;}
    private long claim(long coupon) {return Long.parseLong(tx(() -> service.claim(coupon,101,CLAIM)).get("couponInstanceId").toString());}
    private ObjectNode definition(int quantity) {
        ObjectNode body=JSON.createObjectNode();body.put("name","Synthetic coupon");body.put("scope","SHOP");
        body.put("thresholdFee",50);body.put("discountFee",25);body.put("totalQuantity",quantity);body.put("perUserLimit",2);
        body.put("startsAt",Instant.now().minusSeconds(60).toString());body.put("expiresAt",Instant.now().plusSeconds(3600).toString());body.putArray("eligibleSpuIds").add("10");return body;
    }
    private MarketingCouponReservationRequest reservation(long instance,String group,long discount,long goods,long shop) {
        return new MarketingCouponReservationRequest(101L,"coupon-checkout-"+group,group,null,null,
                Map.of("1",Long.toString(instance)),Map.of(Long.toString(shop),discount),Map.of(Long.toString(instance),discount),
                "a".repeat(64),List.of(new MarketingCouponLine(shop,10L,20L,1,goods)));
    }
    private int count(String table) {return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class);}
    private <T>T tx(Supplier<T> work) {return transaction.execute(status -> work.get());}
    private static <T>List<T> concurrent(int size,Callable<T> work) throws Exception {
        var pool=Executors.newFixedThreadPool(size);CountDownLatch start=new CountDownLatch(1);
        try {List<java.util.concurrent.Future<T>> futures=new ArrayList<>();for(int i=0;i<size;i++)futures.add(pool.submit(() -> {start.await();return work.call();}));start.countDown();List<T> out=new ArrayList<>();for(var future:futures)out.add(future.get(20,TimeUnit.SECONDS));return out;}
        finally {pool.shutdownNow();}
    }
}
