package com.mall4j.cloud.multishop.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponLine;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponQuoteRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponReservationRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponRefundRequest;
import com.mall4j.cloud.api.multishop.dto.MarketingCouponRefundCoverageDTO;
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
import java.time.LocalDateTime;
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
            private String dialect(String sql) {return sql.replace("CAST(? AS JSON)", "?").replace("UTC_TIMESTAMP(3)", "CAST(CURRENT_TIMESTAMP AT TIME ZONE 'UTC' AS TIMESTAMP)");}
        };
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        jdbc.execute("CREATE TABLE morrow_marketing_coupon(coupon_id BIGINT PRIMARY KEY, owner_scope VARCHAR(12),shop_id BIGINT,name VARCHAR(100),threshold_fee BIGINT,discount_fee BIGINT,total_quantity INT,claimed_quantity INT,per_user_limit INT,starts_at TIMESTAMP,expires_at TIMESTAMP,eligible_spu_ids_json VARCHAR(40000),status VARCHAR(16),version INT,created_by BIGINT,updated_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE morrow_marketing_coupon_instance(coupon_instance_id BIGINT PRIMARY KEY,coupon_id BIGINT,user_id BIGINT,claim_idempotency_key VARCHAR(128),coupon_snapshot_json VARCHAR(40000),status VARCHAR(16),reserved_trade_id VARCHAR(100),used_at TIMESTAMP,version INT DEFAULT 1,claimed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,UNIQUE(user_id,claim_idempotency_key))");
        jdbc.execute("CREATE TABLE morrow_marketing_coupon_reservation(reservation_id BIGINT AUTO_INCREMENT PRIMARY KEY,business_key VARCHAR(128) UNIQUE,request_digest VARCHAR(64),user_id BIGINT,payment_group_id VARCHAR(100),coupon_instance_id BIGINT,discount_fee BIGINT,status VARCHAR(16),UNIQUE(payment_group_id,coupon_instance_id))");
        jdbc.execute("CREATE TABLE morrow_marketing_coupon_ledger(ledger_id BIGINT AUTO_INCREMENT PRIMARY KEY,event_key VARCHAR(128) UNIQUE,coupon_instance_id BIGINT,user_id BIGINT,entry_type VARCHAR(16),payment_group_id VARCHAR(100))");
        jdbc.execute("CREATE TABLE morrow_marketing_idempotent_operation(operation_id BIGINT AUTO_INCREMENT PRIMARY KEY,business_key VARCHAR(128) UNIQUE,request_digest VARCHAR(64),action VARCHAR(24),resource_id BIGINT,actor_id BIGINT,request_json VARCHAR(40000),response_json VARCHAR(40000))");
        jdbc.execute("CREATE TABLE morrow_marketing_coupon_refund_operation(business_key VARCHAR(128) PRIMARY KEY,refund_id VARCHAR(100) UNIQUE,user_id BIGINT,payment_group_id VARCHAR(100),request_digest VARCHAR(64),response_json VARCHAR(40000))");
        jdbc.execute("CREATE TABLE morrow_marketing_coupon_refund_state(reservation_id BIGINT PRIMARY KEY,user_id BIGINT,payment_group_id VARCHAR(100),coupon_instance_id BIGINT,original_covered_goods_fee BIGINT,refunded_covered_goods_fee BIGINT,all_covered_items_refunded BOOLEAN,returned_at TIMESTAMP,UNIQUE(payment_group_id,coupon_instance_id))");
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

    @Test void publicWriteStillRejectsOffsetlessDatetimeInput() {
        ObjectNode offsetlessStart = definition(5);
        offsetlessStart.put("startsAt", "2026-12-09T08:52:12.123");
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.create("SHOP", 1L, 11, offsetlessStart)));
        ObjectNode offsetlessExpiry = definition(5);
        offsetlessExpiry.put("expiresAt", "2026-12-09 09:52:12.123");
        assertThrows(ApiV1Exception.class, () -> tx(() -> service.create("SHOP", 1L, 11, offsetlessExpiry)));
        assertEquals(0, count("morrow_marketing_coupon"));
    }

    @Test void createAndUpdateRoundTripUtcMillisecondsWithoutDriverTimezoneShift() {
        ObjectNode body = definition(5);
        body.put("startsAt", "2026-12-09T16:52:12.123+08:00");
        body.put("expiresAt", "2027-01-09T16:52:12.789+08:00");
        Map<String,Object> created = tx(() -> service.create("SHOP", 1L, 11, body));
        assertEquals("2026-12-09T08:52:12.123Z", created.get("startsAt"));
        assertEquals("2027-01-09T08:52:12.789Z", created.get("expiresAt"));
        assertEquals(LocalDateTime.parse("2026-12-09T08:52:12.123"),
                jdbc.queryForObject("SELECT starts_at FROM morrow_marketing_coupon", LocalDateTime.class));
        long couponId = Long.parseLong(created.get("couponId").toString());
        body.put("couponId", Long.toString(couponId)); body.put("version", 1);
        body.put("startsAt", "2026-12-10T01:02:03.456+08:00");
        body.put("expiresAt", "2027-01-10T01:02:03.654+08:00");
        Map<String,Object> updated = tx(() -> service.update("SHOP", 1L, 11, body));
        assertEquals("2026-12-09T17:02:03.456Z", updated.get("startsAt"));
        assertEquals("2027-01-09T17:02:03.654Z", updated.get("expiresAt"));
        assertEquals(updated, service.detail("SHOP", 1L, couponId));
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

    @Test void partialRefundRecordsCoverageAndOnlyFinalFullCoverageReturnsOriginalCoupon() {
        long instance=usedInstance();
        String terms=jdbc.queryForObject("SELECT coupon_snapshot_json FROM morrow_marketing_coupon_instance",String.class);
        Map<String,Object> partial=tx(() -> service.applyRefund(refund(instance,"refund-1",40,false)));
        assertEquals("SUCCEEDED",partial.get("status")); assertEquals(0,partial.get("returnedCount"));
        assertEquals("USED",instanceState()); assertEquals(0,returnEvents());
        // Returning all money is insufficient when some covered items remain.
        tx(() -> service.applyRefund(refund(instance,"refund-money-only",100,false)));
        assertEquals("USED",instanceState());
        Map<String,Object> full=tx(() -> service.applyRefund(refund(instance,"refund-2",100,true)));
        assertEquals(1,full.get("returnedCount")); assertEquals("AVAILABLE",instanceState());
        assertEquals(List.of(Long.toString(instance)), full.get("returnedCouponIds"));
        assertEquals(1,returnEvents());
        assertNull(jdbc.queryForObject("SELECT reserved_trade_id FROM morrow_marketing_coupon_instance",String.class));
        assertNull(jdbc.queryForObject("SELECT used_at FROM morrow_marketing_coupon_instance",java.sql.Timestamp.class));
        assertEquals(terms,jdbc.queryForObject("SELECT coupon_snapshot_json FROM morrow_marketing_coupon_instance",String.class));
        assertEquals(1L,jdbc.queryForObject("SELECT claimed_quantity FROM morrow_marketing_coupon",Long.class));
    }

    @Test void oldRefundReplayAndLaterOldGroupEventsNeverReleaseNewReservationOrConsumption() {
        long instance=usedInstance(); MarketingCouponRefundRequest original=refund(instance,"refund-original",100,true);
        Map<String,Object> first=tx(() -> service.applyRefund(original));
        tx(() -> service.reserve(reservation(instance,"group-2",25,100,1)));
        assertEquals(first,tx(() -> service.applyRefund(original)));
        assertEquals(first,service.queryRefundResult(101,original.businessKey()));
        assertEquals(0,tx(() -> service.confirmPaid(101,"group-1","late-paid-1")).get("count"));
        Map<String,Object> stale=tx(() -> service.applyRefund(refund(instance,"refund-late",20,false)));
        assertEquals(0,stale.get("returnedCount")); assertEquals("RESERVED",instanceState());
        assertEquals("group-2",jdbc.queryForObject("SELECT reserved_trade_id FROM morrow_marketing_coupon_instance",String.class));
        tx(() -> service.confirmPaid(101,"group-2","paid-2"));
        tx(() -> service.applyRefund(refund(instance,"refund-old-full",100,true)));
        assertEquals("USED",instanceState()); assertEquals(1,returnEvents());
        assertEquals("group-2",jdbc.queryForObject("SELECT reserved_trade_id FROM morrow_marketing_coupon_instance",String.class));
    }

    @Test void expiredOriginalTermsAreNotExtendedByRefund() throws Exception {
        long instance=usedInstance();
        ObjectNode terms=(ObjectNode)JSON.readTree(jdbc.queryForObject("SELECT coupon_snapshot_json FROM morrow_marketing_coupon_instance",String.class));
        terms.put("expiresAt","2000-01-01T00:00:00Z");
        jdbc.update("UPDATE morrow_marketing_coupon_instance SET coupon_snapshot_json=?",terms.toString());
        tx(() -> service.applyRefund(refund(instance,"refund-expired",100,true)));
        assertEquals("EXPIRED",instanceState()); assertEquals(1,returnEvents());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM morrow_marketing_coupon_ledger WHERE entry_type='EXPIRE'",Integer.class));
        assertEquals(terms.toString(),jdbc.queryForObject("SELECT coupon_snapshot_json FROM morrow_marketing_coupon_instance",String.class));
    }

    @Test void concurrentSameRefundReturnsOneCouponAndPersistsOneOperation() throws Exception {
        long instance=usedInstance(); MarketingCouponRefundRequest request=refund(instance,"refund-concurrent",100,true);
        List<Map<String,Object>> results=concurrent(4,() -> tx(() -> service.applyRefund(request)));
        assertTrue(results.stream().allMatch(result -> "SUCCEEDED".equals(result.get("status"))));
        assertEquals(1,returnEvents()); assertEquals(1,count("morrow_marketing_coupon_refund_operation"));
        assertEquals(1,count("morrow_marketing_coupon_refund_state")); assertEquals("AVAILABLE",instanceState());
    }

    @Test void concurrentDifferentRefundsOnSameGroupReturnCouponOnce() throws Exception {
        long instance=usedInstance(); AtomicLong events=new AtomicLong();
        List<Map<String,Object>> results=concurrent(4,() -> tx(() -> service.applyRefund(refund(instance,"refund-race-"+events.incrementAndGet(),100,true))));
        assertEquals(1L,results.stream().mapToLong(row -> ((Number)row.get("returnedCount")).longValue()).sum());
        assertEquals(1,returnEvents()); assertEquals(4,count("morrow_marketing_coupon_refund_operation"));
    }

    @Test void businessKeyAndRefundIdCannotBeReboundAndForeignUserCannotQueryResult() {
        long instance=usedInstance(); MarketingCouponRefundRequest request=refund(instance,"refund-fixed",40,false);
        tx(() -> service.applyRefund(request));
        assertThrows(ApiV1Exception.class,() -> tx(() -> service.applyRefund(refund(instance,"refund-fixed",100,true))));
        assertThrows(ApiV1Exception.class,() -> tx(() -> service.applyRefund(new MarketingCouponRefundRequest(101L,"other-key",request.refundId(),"group-1",request.coupons()))));
        assertThrows(ApiV1Exception.class,() -> tx(() -> service.applyRefund(new MarketingCouponRefundRequest(102L,request.businessKey(),request.refundId(),"group-1",request.coupons()))));
        assertEquals("NOT_FOUND",service.queryRefundResult(102,request.businessKey()).get("status"));
        assertEquals("NOT_FOUND",service.queryRefundResult(101,"unknown-key").get("status"));
        assertEquals("USED",instanceState()); assertEquals(0,returnEvents());
    }

    @Test void latePartialCoverageCannotRegressWatermarkAndOriginalBasisCannotChange() {
        long instance=usedInstance();
        tx(() -> service.applyRefund(refund(instance,"refund-newer",80,false)));
        tx(() -> service.applyRefund(refund(instance,"refund-older",20,false)));
        assertEquals(80L,jdbc.queryForObject("SELECT refunded_covered_goods_fee FROM morrow_marketing_coupon_refund_state",Long.class));
        var changed=new MarketingCouponRefundRequest(101L,"refund-change-basis","refund-change-basis","group-1",List.of(new MarketingCouponRefundCoverageDTO(Long.toString(instance),200L,100L,false)));
        assertThrows(ApiV1Exception.class,() -> tx(() -> service.applyRefund(changed)));
        assertEquals(2,count("morrow_marketing_coupon_refund_operation"));
    }

    @Test void missingAndUnpaidReservationsCannotProduceSuccessfulCompensation() {
        long instance=claim(offer(5));
        assertEquals("NOT_FOUND",tx(() -> service.applyRefund(refund(instance,"refund-missing",100,true))).get("status"));
        assertEquals(0,count("morrow_marketing_coupon_refund_operation"));
        tx(() -> service.reserve(reservation(instance,"group-1",25,100,1)));
        assertThrows(ApiV1Exception.class,() -> tx(() -> service.applyRefund(refund(instance,"refund-unpaid",100,true))));
        assertEquals(0,count("morrow_marketing_coupon_refund_operation")); assertEquals("RESERVED",instanceState());
    }

    @Test void pointsOnlyRefundHasStableNotRequiredResultWithoutCouponReservation() {
        var request = new MarketingCouponRefundRequest(101L,"points-only-refund","points-only-refund","points-only-group",List.of());
        Map<String,Object> response = tx(() -> service.applyRefund(request));
        assertEquals("NOT_REQUIRED", response.get("status"));
        assertEquals(List.of(), response.get("returnedCouponIds"));
        assertEquals(response, tx(() -> service.applyRefund(request)));
        assertEquals(response, service.queryRefundResult(101, request.businessKey()));
        assertEquals(0,count("morrow_marketing_coupon_refund_state"));
    }

    @Test void allOriginalInstancesAreRequiredAndMultiCouponMutationRollsBackOnConflict() {
        long first=usedInstance();
        // Seed another original used instance to exercise the multi-coupon atomic boundary.
        jdbc.update("INSERT INTO morrow_marketing_coupon_instance(coupon_instance_id,coupon_id,user_id,claim_idempotency_key,coupon_snapshot_json,status,reserved_trade_id) SELECT coupon_instance_id+1,coupon_id,user_id,'second-claim',coupon_snapshot_json,'AVAILABLE','group-1' FROM morrow_marketing_coupon_instance");
        long second=first+1;
        jdbc.update("INSERT INTO morrow_marketing_coupon_reservation(business_key,request_digest,user_id,payment_group_id,coupon_instance_id,discount_fee,status) VALUES('second-reservation',?,101,'group-1',?,25,'USED')","a".repeat(64),second);
        assertThrows(ApiV1Exception.class,() -> tx(() -> service.applyRefund(refund(first,"refund-omitted",100,true))));
        var both=new MarketingCouponRefundRequest(101L,"refund-both","refund-both","group-1",List.of(new MarketingCouponRefundCoverageDTO(Long.toString(first),100L,100L,true),new MarketingCouponRefundCoverageDTO(Long.toString(second),100L,100L,true)));
        assertThrows(ApiV1Exception.class,() -> tx(() -> service.applyRefund(both)));
        assertEquals("USED",jdbc.queryForObject("SELECT status FROM morrow_marketing_coupon_instance WHERE coupon_instance_id=?",String.class,first));
        assertEquals(0,returnEvents()); assertEquals(0,count("morrow_marketing_coupon_refund_state"));
    }

    @Test void invalidCoverageAndForeignOriginalGroupFailWithoutMutations() {
        long instance=usedInstance();
        for (var coverage:List.of(new MarketingCouponRefundCoverageDTO(Long.toString(instance),100L,101L,true),
                new MarketingCouponRefundCoverageDTO(Long.toString(instance),100L,50L,true),
                new MarketingCouponRefundCoverageDTO(Long.toString(instance),100L,-1L,false),
                new MarketingCouponRefundCoverageDTO(Long.toString(instance),0L,0L,true))) {
            assertThrows(ApiV1Exception.class,() -> tx(() -> service.applyRefund(new MarketingCouponRefundRequest(101L,"invalid-key","invalid-refund","group-1",List.of(coverage)))));
        }
        assertThrows(ApiV1Exception.class,() -> tx(() -> service.applyRefund(new MarketingCouponRefundRequest(101L,"duplicate-key","duplicate-refund","group-1",List.of(new MarketingCouponRefundCoverageDTO(Long.toString(instance),100L,100L,true),new MarketingCouponRefundCoverageDTO(Long.toString(instance),100L,100L,true))))));
        assertEquals("NOT_FOUND",tx(() -> service.applyRefund(new MarketingCouponRefundRequest(102L,"foreign-key","foreign-refund","group-1",List.of(new MarketingCouponRefundCoverageDTO(Long.toString(instance),100L,100L,true))))).get("status"));
        assertEquals(0,count("morrow_marketing_coupon_refund_operation")); assertEquals(0,returnEvents());
    }

    private long usedInstance() {long instance=claim(offer(5));tx(() -> service.reserve(reservation(instance,"group-1",25,100,1)));tx(() -> service.confirmPaid(101,"group-1","paid-1"));return instance;}
    private MarketingCouponRefundRequest refund(long instance,String id,long cumulative,boolean full) {return new MarketingCouponRefundRequest(101L,"coupon-"+id,id,"group-1",List.of(new MarketingCouponRefundCoverageDTO(Long.toString(instance),100L,cumulative,full)));}
    private String instanceState() {return jdbc.queryForObject("SELECT status FROM morrow_marketing_coupon_instance",String.class);}
    private int returnEvents() {return jdbc.queryForObject("SELECT COUNT(*) FROM morrow_marketing_coupon_ledger WHERE entry_type='RETURN'",Integer.class);}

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
