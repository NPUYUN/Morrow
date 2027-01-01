package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.model.AftersaleRefundAuthorization;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.awaitility.Awaitility.await;

/** Real SQL transactions exercise immutable snapshots and restart/unknown-response recovery. */
class MarketingRefundOutboxServiceTest {
    private JdbcTemplate jdbc;
    private TransactionTemplate transaction;
    private final ObjectMapper json=new ObjectMapper();
    private PointsFeignClient points;
    private CouponFeignClient coupons;
    private MarketingRefundOutboxService service;

    @BeforeEach void setup() {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(source);transaction=new TransactionTemplate(new DataSourceTransactionManager(source));
        points=mock(PointsFeignClient.class);coupons=mock(CouponFeignClient.class);
        service=new MarketingRefundOutboxService(jdbc,json,points,coupons);
        jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.order.service.MerchantMessageTestSqlFunctions.utcTimestamp'");
        jdbc.execute("CREATE TABLE order_marketing_paid_state(payment_group_id VARCHAR(100) PRIMARY KEY,user_id BIGINT,original_paid_goods_fee BIGINT,status VARCHAR(16) DEFAULT 'PENDING',created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE order_marketing_refund_outbox(outbox_id BIGINT AUTO_INCREMENT PRIMARY KEY,business_key VARCHAR(128) UNIQUE,refund_id VARCHAR(64) UNIQUE,payment_group_id VARCHAR(100),user_id BIGINT,payload_json VARCHAR(20000),status VARCHAR(16) DEFAULT 'PENDING',result_json VARCHAR(20000),attempts INT DEFAULT 0,last_error_code VARCHAR(64),next_attempt_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE morrow_exchange_order(order_item_id BIGINT PRIMARY KEY,user_id BIGINT,payment_group_id VARCHAR(100),points_used BIGINT)");
        jdbc.execute("CREATE TABLE checkout_payment_group_order(payment_group_id VARCHAR(100),order_id BIGINT,active INT)");
        jdbc.execute("CREATE TABLE order_item(order_item_id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,count INT)");
        jdbc.execute("CREATE TABLE order_item_marketing_allocation(order_item_id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,shop_id BIGINT,quote_id VARCHAR(80),goods_fee BIGINT,points_fee BIGINT,shop_coupon_fee BIGINT,platform_coupon_fee BIGINT,paid_goods_fee BIGINT,shop_coupon_instance_id BIGINT,platform_coupon_instance_id BIGINT)");
        jdbc.execute("CREATE TABLE order_item_settlement_snapshot(order_item_id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,shop_id BIGINT,quote_id VARCHAR(80),source VARCHAR(40),quantity INT,paid_goods_fee BIGINT)");
        jdbc.execute("CREATE VIEW effective_order_item_marketing_allocation AS SELECT * FROM order_item_marketing_allocation");
        jdbc.execute("CREATE VIEW effective_order_item_settlement_snapshot AS SELECT * FROM order_item_settlement_snapshot");
        jdbc.execute("CREATE TABLE order_item_refund_ledger(aftersale_id BIGINT,user_id BIGINT,order_item_id BIGINT,quantity INT,refund_goods_fee BIGINT,status VARCHAR(16))");
        jdbc.execute("CREATE TABLE order_aftersale(aftersale_id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,shop_id BIGINT,status VARCHAR(24),refund_authorization_id VARCHAR(80),refund_id VARCHAR(80))");
        jdbc.execute("CREATE TABLE order_aftersale_refund_authorization(authorization_id VARCHAR(80) PRIMARY KEY,business_key VARCHAR(100),aftersale_id BIGINT,order_id BIGINT,user_id BIGINT,shop_id BIGINT,payment_group_id VARCHAR(100),amount_fee BIGINT,authorized_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE order_aftersale_refund_result_event(authorization_id VARCHAR(80),refund_id VARCHAR(80),status VARCHAR(16))");
        jdbc.execute("CREATE TABLE order_aftersale_event(aftersale_id BIGINT,code VARCHAR(64),actor_type VARCHAR(32))");
        jdbc.update("INSERT INTO checkout_payment_group_order VALUES('paid-group',100,1),('paid-group',101,1)");
        jdbc.update("INSERT INTO order_item VALUES(1000,100,7,3),(1001,101,7,1)");
        jdbc.update("INSERT INTO order_item_marketing_allocation VALUES(1000,100,7,20,'quote',300,10,40,50,200,501,601),(1001,101,7,21,'quote',100,0,0,20,80,NULL,601)");
        jdbc.update("INSERT INTO order_item_settlement_snapshot VALUES(1000,100,7,20,'quote','SERVER_CHECKOUT_SNAPSHOT',3,200),(1001,101,7,21,'quote','SERVER_CHECKOUT_SNAPSHOT',1,80)");
    }

    @Test void ordinaryCashRefundDoesNotCreateRightsObligationOrCallRightsServices() {
        tx(()->{service.enqueue(auth(),"1");return null;});
        assertEquals(0,count("order_marketing_refund_outbox"));verifyNoInteractions(points,coupons);
    }

    @Test void recoveryRebuildsOnlyACompletedRefundWithAConfirmedSuccessAndKeepsItsOriginalIdempotencyKey() throws Exception {
        paid();
        refund(1,1000,1,67,"SUCCEEDED");
        jdbc.update("INSERT INTO order_aftersale VALUES(900,100,7,20,'COMPLETED','auth-900','refund-900')");
        jdbc.update("INSERT INTO order_aftersale_refund_authorization VALUES('auth-900','aftersale:900',900,100,7,20,'paid-group',67,CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO order_aftersale_refund_result_event VALUES('auth-900','refund-900','FAILED')");

        assertEquals(0,tx(()->service.recoverOneMissingCompletedRefund()));
        jdbc.update("UPDATE order_aftersale_refund_result_event SET status='SUCCEEDED' WHERE authorization_id='auth-900'");
        assertEquals(1,tx(()->service.recoverOneMissingCompletedRefund()));
        assertEquals(0,tx(()->service.recoverOneMissingCompletedRefund()));
        assertEquals(1,count("order_marketing_refund_outbox"));
        var body=payload(1);
        assertEquals("refund-900",body.points().refundId());
        assertEquals("marketing-refund-refund-900",body.points().businessKey());
        assertEquals(67L,body.points().cumulativeRefundedGroupGoodsFee());
    }

    @Test void snapshotIsImmutableAndUsesAllShopsAndConfirmedRefundsOnly() throws Exception {
        paid();refund(1,1000,1,67,"SUCCEEDED");refund(2,1001,1,80,"UNKNOWN");enqueue("1");
        var body=payload(1);
        assertEquals(280L,body.points().originalGroupPaidGoodsFee());
        assertEquals(67L,body.points().cumulativeRefundedGroupGoodsFee());
        assertEquals(4L,body.points().lines().get(0).cumulativeRefundedPoints());
        assertEquals(2,body.coupons().coupons().size());
        assertTrue(body.coupons().coupons().stream().noneMatch(c->c.allCoveredItemsRefunded()));
        refund(3,1000,2,133,"SUCCEEDED");refund(4,1001,1,80,"SUCCEEDED");
        assertEquals(body,payload(1)); // Retrying never re-prices an existing business intention.
        enqueue("2");assertTrue(payload(2).coupons().coupons().stream().allMatch(c->c.allCoveredItemsRefunded()));
        assertEquals(280L,payload(2).points().cumulativeRefundedGroupGoodsFee());
    }

    @Test void repeatedTrustedEventKeepsOneOriginalBody() throws Exception {
        paid();refund(1,1000,1,67,"SUCCEEDED");enqueue("1");var original=payload(1);
        refund(2,1000,1,67,"SUCCEEDED");enqueue("1");
        assertEquals(1,count("order_marketing_refund_outbox"));assertEquals(original,payload(1));
    }

    @Test void invalidSnapshotRollsBackRefundLedgerAndOutboxTogether() {
        paid();jdbc.update("UPDATE order_item_settlement_snapshot SET user_id=999 WHERE order_item_id=1000");
        assertThrows(ApiV1Exception.class,()->tx(()->{refund(1,1000,1,67,"SUCCEEDED");service.enqueue(auth(),"1");return null;}));
        assertEquals(0,count("order_item_refund_ledger"));assertEquals(0,count("order_marketing_refund_outbox"));
    }

    @Test void overRefundedQuantityCannotCreateACompensationSnapshot() {
        paid();refund(1,1000,4,200,"SUCCEEDED");
        assertThrows(ApiV1Exception.class,()->enqueue("1"));assertEquals(0,count("order_marketing_refund_outbox"));
    }

    @Test void paidMarkerCannotChangeItsOwnerOrOriginalCashAmount() {
        paid();assertThrows(ApiV1Exception.class,()->tx(()->{service.beginPaid(7,"paid-group",999);return null;}));
        assertThrows(ApiV1Exception.class,()->tx(()->{service.beginPaid(8,"paid-group",280);return null;}));
        assertThrows(ApiV1Exception.class,()->service.requireRefundSnapshot(7,"paid-group",999,"quote"));
    }

    @Test void lostApplyResponseAndRestartRecoverTheOriginalKeyWithoutDoubleApplication() throws Exception {
        paid();refund(1,1000,1,67,"SUCCEEDED");enqueue("1");
        when(points.queryRefundResult(any())).thenReturn(ServerResponseEntity.success(Map.of("status","NOT_FOUND")))
                .thenReturn(ServerResponseEntity.success(pointResult("1")));
        when(points.applyRefund(any())).thenThrow(new RuntimeException("lost response"));
        tx(()->{service.dispatchOne(1);return null;});assertEquals("UNKNOWN",status(1));
        when(coupons.queryRefundResult(any())).thenReturn(ServerResponseEntity.success(Map.of("status","NOT_FOUND")));
        when(coupons.applyRefund(any())).thenReturn(ServerResponseEntity.success(couponResult("1")));
        service=new MarketingRefundOutboxService(jdbc,json,points,coupons); // Fresh process, same durable database.
        jdbc.update("UPDATE order_marketing_refund_outbox SET next_attempt_at=DATEADD('MINUTE',1,UTC_TIMESTAMP(3)) WHERE outbox_id=1");
        assertFalse(tx(()->service.dispatchOne(1))); // stale candidate from another instance
        verify(points, times(1)).queryRefundResult(any());
        // Use a definitely elapsed deadline, independent of timestamp rounding on fast machines.
        jdbc.update("UPDATE order_marketing_refund_outbox SET next_attempt_at=DATEADD('SECOND',-1,UTC_TIMESTAMP(3)) WHERE outbox_id=1");
        tx(()->{service.dispatchOne(1);return null;});assertEquals("SENT",status(1));
        tx(()->{service.dispatchOne(1);return null;});
        verify(points,times(1)).applyRefund(any());verify(coupons,times(1)).applyRefund(any());
        assertEquals("COMPLETED",service.result("1",7).status());
        assertEquals(4L,service.result("1",7).refundedPoints());
    }

    @Test void successfulCashResultDoesNotFabricateZeroRightsWhileRecoveryIsPending() {
        paid();refund(1,1000,1,67,"SUCCEEDED");enqueue("1");
        var result=service.result("1",7);assertEquals("PENDING",result.status());
        assertNull(result.refundedPoints());assertNull(result.reversedRewardPoints());assertNull(result.returnedCouponIds());
        assertNull(service.result("1",8).refundedPoints());
    }

    @Test void malformedSuccessOrAnotherBusinessResultCannotAcknowledgeTheOutbox() {
        paid();refund(1,1000,1,67,"SUCCEEDED");enqueue("1");
        when(points.queryRefundResult(any())).thenReturn(ServerResponseEntity.success(Map.of("status","SUCCEEDED")));
        tx(()->{service.dispatchOne(1);return null;});assertEquals("UNKNOWN",status(1));verifyNoInteractions(coupons);
    }

    @Test void retryDeadlineUsesUtcDatabaseWallClockRatherThanTheJvmTimezone() {
        paid();refund(1,1000,1,67,"SUCCEEDED");enqueue("1");
        when(points.queryRefundResult(any())).thenThrow(new RuntimeException("offline"));
        var before=java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        tx(()->{service.dispatchOne(1);return null;});
        var due=jdbc.queryForObject("SELECT next_attempt_at FROM order_marketing_refund_outbox WHERE outbox_id=1",java.time.LocalDateTime.class);
        assertTrue(due.isAfter(before.plusSeconds(8)));assertTrue(due.isBefore(before.plusSeconds(15)));
    }

    @Test void laterGroupRefundWaitsForEarlierUnknownRefund() {
        paid();refund(1,1000,1,67,"SUCCEEDED");enqueue("1");refund(2,1000,1,67,"SUCCEEDED");enqueue("2");
        tx(()->{service.dispatchOne(2);return null;});assertEquals("PENDING",status(2));verifyNoInteractions(points,coupons);
    }

    @Test void deferredHeadDoesNotStarveOtherGroups() {
        paid();refund(1,1000,1,67,"SUCCEEDED");enqueue("1");
        jdbc.update("UPDATE order_marketing_refund_outbox SET next_attempt_at=DATEADD('MINUTE',1,UTC_TIMESTAMP(3))");
        for(int i=2;i<=52;i++) enqueue(Integer.toString(i));
        jdbc.update("UPDATE order_marketing_refund_outbox SET payment_group_id='independent' WHERE outbox_id=52");
        assertEquals(List.of(52L),service.dueIds());
    }

    @EnableTransactionManagement
    static class Transactions {}

    @Test void realCommitWakesBothSameGroupRowsInOrderWithoutTimerAndRollbackDoesNot() {
        paid();refund(1,1000,1,67,"SUCCEEDED");
        try(var context=new AnnotationConfigApplicationContext()) {
            context.register(Transactions.class,MarketingRefundOutboxDispatcher.class);
            context.registerBean(PlatformTransactionManager.class,transaction::getTransactionManager);
            context.registerBean(MarketingRefundOutboxService.class,()->service);
            context.refresh();
            var managed=context.getBean(MarketingRefundOutboxService.class);
            transaction.executeWithoutResult(s->{
                managed.enqueue(auth(),"rolled-back");
                s.setRollbackOnly();
            });
            assertEquals(0,count("order_marketing_refund_outbox"));
            verifyNoInteractions(points,coupons);
            when(points.queryRefundResult(any())).thenReturn(ServerResponseEntity.success(pointResult("1")))
                    .thenReturn(ServerResponseEntity.success(pointResult("2")));
            when(coupons.queryRefundResult(any())).thenReturn(ServerResponseEntity.success(couponResult("1")))
                    .thenReturn(ServerResponseEntity.success(couponResult("2")));
            tx(()->{
                managed.enqueue(auth(),"1");
                refund(2,1000,1,67,"SUCCEEDED");
                managed.enqueue(auth(),"2");
                assertEquals(1,managed.dueIds().size());
                verifyNoInteractions(points,coupons);
                return null;
            });
            await().atMost(java.time.Duration.ofSeconds(3)).until(
                    ()->"COMPLETED".equals(managed.result("2",7).status()));
            assertEquals("COMPLETED",managed.result("1",7).status());
            verify(points,times(2)).queryRefundResult(any());
            verify(coupons,times(2)).queryRefundResult(any());
            verify(points,never()).applyRefund(any());
            verify(coupons,never()).applyRefund(any());
        }
    }

    @Test void paidRewardsMustFinishBeforeRefundCompensationIsDispatched() {
        tx(()->{service.beginPaid(7,"paid-group",280);return null;});
        refund(1,1000,1,67,"SUCCEEDED");enqueue("1");
        tx(()->{service.dispatchOne(1);return null;});assertEquals("UNKNOWN",status(1));verifyNoInteractions(points,coupons);
    }

    @Test void exchangeCompensationCarriesPointsSeparatelyFromZeroCnySnapshot() throws Exception {
        jdbc.update("UPDATE order_item_marketing_allocation SET goods_fee=0,points_fee=0,shop_coupon_fee=0,platform_coupon_fee=0,paid_goods_fee=0,shop_coupon_instance_id=NULL,platform_coupon_instance_id=NULL");jdbc.update("UPDATE order_item_settlement_snapshot SET paid_goods_fee=0,source='POINT_EXCHANGE_SNAPSHOT'");jdbc.update("INSERT INTO morrow_exchange_order VALUES(1000,7,'paid-group',300)");
        tx(()->{service.beginPaid(7,"paid-group",0);service.completePaid(7,"paid-group");return null;});refund(1,1000,1,0,"SUCCEEDED");enqueue("zero-1");var first=payload(1);assertEquals(0L,first.points().originalGroupPaidGoodsFee());assertEquals(100L,first.points().lines().get(0).cumulativeRefundedPoints());assertTrue(first.coupons().coupons().isEmpty());
    }
    private void paid(){tx(()->{service.beginPaid(7,"paid-group",280);service.completePaid(7,"paid-group");return null;});}
    private void refund(long id,long item,int quantity,long fee,String status){jdbc.update("INSERT INTO order_item_refund_ledger VALUES(?,7,?,?,?,?)",id,item,quantity,fee,status);}
    private void enqueue(String refund){tx(()->{service.enqueue(auth(),refund);return null;});}
    private AftersaleRefundAuthorization auth(){var a=new AftersaleRefundAuthorization();a.setPaymentGroupId("paid-group");a.setUserId(7L);a.setOrderId(100L);return a;}
    private <T>T tx(Supplier<T> action){return transaction.execute(s->action.get());}
    private long count(String table){return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Long.class);}
    private String status(long id){return jdbc.queryForObject("SELECT status FROM order_marketing_refund_outbox WHERE outbox_id=?",String.class,id);}
    private MarketingRefundOutboxService.Payload payload(long id)throws Exception{return json.readValue(jdbc.queryForObject("SELECT payload_json FROM order_marketing_refund_outbox WHERE outbox_id=?",String.class,id),MarketingRefundOutboxService.Payload.class);}
    private Map<String,Object> pointResult(String refund){return Map.of("status","SUCCEEDED","businessKey","marketing-refund-"+refund,"refundId",refund,"paymentGroupId","paid-group","refundedPoints",4L,"reversedRewardPoints",1L);}
    private Map<String,Object> couponResult(String refund){return Map.of("status","SUCCEEDED","businessKey","marketing-refund-"+refund,"refundId",refund,"paymentGroupId","paid-group","returnedCouponIds",List.of());}
}
