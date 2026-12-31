package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.multishop.feign.CouponFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.api.user.feign.PointsFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.order.bo.PayNotifyBO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.feign.OrderFeignController;
import com.mall4j.cloud.order.listener.OrderNotifyConsumer;
import com.mall4j.cloud.order.mapper.MarketingSettlementMapper;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.service.impl.OrderServiceImpl;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.messaging.support.GenericMessage;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Controlled timing with actual order/marketing MyBatis SQL and committed Spring transactions. */
class OrderPaidReadinessTest {
    private JdbcTemplate jdbc;
    private OrderService orders;
    private MarketingRefundOutboxService rights;
    private ReadyBoundary rightsTarget;
    private MarketingSettlementService marketing;
    private final PointsFeignClient points=mock(PointsFeignClient.class);
    private final CouponFeignClient coupons=mock(CouponFeignClient.class);
    private final RocketMQTemplate stock=mock(RocketMQTemplate.class);
    private OrderNotifyConsumer listener;
    private OrderFeignController direct;

    @BeforeEach void setup() throws Exception {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.order.service.MerchantMessageTestSqlFunctions.utcTimestamp'");
        jdbc.execute("CREATE TABLE `order`(order_id BIGINT PRIMARY KEY,user_id BIGINT,shop_id BIGINT,status INT,is_payed INT,version BIGINT,total BIGINT,update_time TIMESTAMP,pay_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE checkout_payment_group(payment_group_id VARCHAR(100) PRIMARY KEY,user_id BIGINT,settlement_attempt_id VARCHAR(100),status VARCHAR(20),update_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE checkout_payment_group_order(payment_group_id VARCHAR(100),order_id BIGINT,active INT)");
        jdbc.execute("CREATE TABLE order_item(order_item_id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,shop_id BIGINT,count INT)");
        jdbc.execute("CREATE TABLE effective_order_item_marketing_allocation(order_item_id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,shop_id BIGINT,quote_id VARCHAR(80),goods_fee BIGINT,paid_goods_fee BIGINT,points_fee BIGINT,shop_coupon_fee BIGINT,platform_coupon_fee BIGINT,shop_coupon_instance_id VARCHAR(100),platform_coupon_instance_id VARCHAR(100))");
        jdbc.execute("CREATE TABLE effective_order_item_settlement_snapshot(order_item_id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,shop_id BIGINT,quote_id VARCHAR(80),paid_goods_fee BIGINT,source VARCHAR(50),quantity INT)");
        jdbc.execute("CREATE TABLE morrow_exchange_order(order_item_id BIGINT,user_id BIGINT,payment_group_id VARCHAR(100),points_used BIGINT)");
        jdbc.execute("CREATE TABLE order_item_refund_ledger(order_item_id BIGINT,user_id BIGINT,status VARCHAR(20),quantity INT,refund_goods_fee BIGINT)");
        jdbc.execute("CREATE TABLE order_marketing_paid_state(payment_group_id VARCHAR(100) PRIMARY KEY,user_id BIGINT,original_paid_goods_fee BIGINT,status VARCHAR(20) DEFAULT 'PENDING',created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO `order` VALUES(500,7,200,1,0,1,19900,CURRENT_TIMESTAMP,NULL)");
        jdbc.update("INSERT INTO checkout_payment_group VALUES('group',7,'attempt','PAID',CURRENT_TIMESTAMP)");
        jdbc.update("INSERT INTO checkout_payment_group_order VALUES('group',500,1)");
        jdbc.update("INSERT INTO order_item VALUES(701,500,7,200,1)");
        jdbc.update("INSERT INTO effective_order_item_marketing_allocation VALUES(701,500,7,200,'quote',19900,19900,0,0,0,NULL,NULL)");
        jdbc.update("INSERT INTO effective_order_item_settlement_snapshot VALUES(701,500,7,200,'quote',19900,'SERVER_CHECKOUT_SNAPSHOT',1)");
        var factory=new SqlSessionFactoryBean();factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("mapper/MarketingSettlementMapper.xml"),new ClassPathResource("mapper/OrderMapper.xml"));
        var session=new SqlSessionTemplate(factory.getObject());
        var manager=new DataSourceTransactionManager(source);
        var order=new OrderServiceImpl();
        ReflectionTestUtils.setField(order,"orderMapper",session.getMapper(OrderMapper.class));
        ReflectionTestUtils.setField(order,"consumerMessages",mock(ConsumerMessageOutbox.class));
        orders=proxy(order,manager);
        rightsTarget=new ReadyBoundary(jdbc,points,coupons);
        rights=proxy(rightsTarget,manager);
        marketing=new MarketingSettlementService(session.getMapper(MarketingSettlementMapper.class),points,coupons);
        ReflectionTestUtils.setField(marketing,"marketingTransactionsEnabled",true);
        ReflectionTestUtils.setField(marketing,"commercialSettlement",mock(CommercialSettlementService.class));
        ReflectionTestUtils.setField(marketing,"refundOutbox",rights);
        when(points.confirmPaid(any())).thenReturn(ServerResponseEntity.success(Map.of("status","NOT_REQUIRED")));
        when(coupons.confirmPaid(any())).thenReturn(ServerResponseEntity.success(Map.of("status","NOT_REQUIRED")));
        when(points.grant(any())).thenReturn(ServerResponseEntity.success(Map.of("delta",199)));
        var sent=mock(SendResult.class);when(sent.getSendStatus()).thenReturn(SendStatus.SEND_OK);
        doReturn(sent).when(stock).syncSend(anyString(),any(GenericMessage.class));
        listener=new OrderNotifyConsumer();
        ReflectionTestUtils.setField(listener,"orderService",orders);
        ReflectionTestUtils.setField(listener,"marketingSettlementService",marketing);
        ReflectionTestUtils.setField(listener,"orderNotifyStockTemplate",stock);
        direct=new OrderFeignController();
        ReflectionTestUtils.setField(direct,"orderService",orders);
        ReflectionTestUtils.setField(direct,"marketingSettlementService",marketing);
    }

    @ParameterizedTest
    @ValueSource(booleans={false,true})
    void paidActionsAreHiddenUntilRightsAreReadyForBothNotificationEntrypoints(boolean directEntry) throws Exception {
        var paused=new CountDownLatch(1);var release=new CountDownLatch(1);
        pauseBeforeReady(paused,release);
        var executor=Executors.newSingleThreadExecutor();
        var future=executor.submit(()->notify(directEntry));
        try {
            assertTrue(paused.await(4,TimeUnit.SECONDS));
            verify(points).grant(any()); // The real coordinator has already received the grant reply.
            assertEquals("PENDING",paidState());
            assertEquals(1,orderStatus());
            assertFalse(actions().contains("CANCEL_PAID"));
            release.countDown();future.get(5,TimeUnit.SECONDS);
            assertEquals("READY",paidState());
            assertEquals(2,orderStatus());
            assertTrue(actions().contains("CANCEL_PAID"));
            assertDoesNotThrow(()->rights.requireRefundSnapshot(7,"group",500,"quote"));
        } finally {
            release.countDown();executor.shutdownNow();assertTrue(executor.awaitTermination(5,TimeUnit.SECONDS));
        }
    }

    @Test void formerSequenceExposesTheExactPaidButIneligibleWindow() throws Exception {
        var paused=new CountDownLatch(1);var release=new CountDownLatch(1);
        pauseBeforeReady(paused,release);
        orders.updateByToPaySuccess(List.of(500L)); // The previous listener's committed first step.
        var executor=Executors.newSingleThreadExecutor();
        var future=executor.submit(()->marketing.confirmPaid(List.of(500L)));
        try {
            assertTrue(paused.await(4,TimeUnit.SECONDS));
            verify(points).grant(any());
            assertTrue(actions().contains("CANCEL_PAID"));
            assertEquals("PENDING",paidState());
            assertEquals("AFTERSALE_INELIGIBLE",assertThrows(ApiV1Exception.class,
                    ()->rights.requireRefundSnapshot(7,"group",500,"quote")).getCode());
            release.countDown();future.get(5,TimeUnit.SECONDS);
        } finally {
            release.countDown();executor.shutdownNow();assertTrue(executor.awaitTermination(5,TimeUnit.SECONDS));
        }
    }

    @Test void failedRightsKeepTheOriginalNotificationRetryableWithoutExposingPaidState() {
        when(points.grant(any())).thenThrow(new IllegalStateException("controlled reply failure"))
                .thenReturn(ServerResponseEntity.success(Map.of("delta",199)));
        assertThrows(IllegalStateException.class,()->notify(false));
        assertEquals("PENDING",paidState());assertEquals(1,orderStatus());
        assertFalse(actions().contains("CANCEL_PAID"));verifyNoInteractions(stock);
        notify(false);
        assertEquals("READY",paidState());assertEquals(2,orderStatus());
        assertEquals(2L,jdbc.queryForObject("SELECT version FROM `order` WHERE order_id=500",Long.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM order_marketing_paid_state",Integer.class));
    }

    @ParameterizedTest
    @ValueSource(strings={"DELETE FROM effective_order_item_settlement_snapshot","UPDATE checkout_payment_group SET user_id=8"})
    void missingSnapshotOrForeignOwnerNeverEnablesPaidActions(String mutation) {
        jdbc.update(mutation);
        assertThrows(ApiV1Exception.class,()->notify(false));
        assertEquals(1,orderStatus());assertFalse(actions().contains("CANCEL_PAID"));
        verifyNoInteractions(stock);
    }

    @Test void legacyOrdersWithoutCheckoutGroupsKeepTheirExistingPaymentPath() {
        jdbc.update("DELETE FROM checkout_payment_group_order");jdbc.update("DELETE FROM checkout_payment_group");
        notify(false);
        assertEquals(2,orderStatus());verifyNoInteractions(points,coupons);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM order_marketing_paid_state",Integer.class));
    }

    private void notify(boolean directEntry) {
        if(directEntry)assertTrue(direct.updateOrderState(List.of(500L)).isSuccess());
        else listener.onMessage(new PayNotifyBO(List.of(500L)));
    }
    private void pauseBeforeReady(CountDownLatch paused,CountDownLatch release) {
        rightsTarget.beforeReady=()->{
            paused.countDown();
            try { assertTrue(release.await(5,TimeUnit.SECONDS)); }
            catch(InterruptedException stopped) { Thread.currentThread().interrupt();throw new IllegalStateException(stopped); }
        };
    }
    static class ReadyBoundary extends MarketingRefundOutboxService {
        volatile Runnable beforeReady;
        ReadyBoundary(JdbcTemplate jdbc,PointsFeignClient points,CouponFeignClient coupons) {
            super(jdbc,new ObjectMapper(),points,coupons);
        }
        @Override @Transactional(rollbackFor=Exception.class)
        public void completePaid(long userId,String group) {
            if(beforeReady!=null)beforeReady.run();
            super.completePaid(userId,group);
        }
    }
    private String paidState(){return jdbc.queryForObject("SELECT status FROM order_marketing_paid_state WHERE payment_group_id='group'",String.class);}
    private int orderStatus(){return jdbc.queryForObject("SELECT status FROM `order` WHERE order_id=500",Integer.class);}
    @SuppressWarnings("unchecked")
    private List<String> actions() {
        var order=new Order();order.setOrderId(500L);order.setUserId(7L);order.setStatus(orderStatus());
        order.setIsPayed(jdbc.queryForObject("SELECT is_payed FROM `order` WHERE order_id=500",Integer.class));
        var group=new CheckoutPaymentGroupVO();group.setPaymentGroupId("group");group.setUserId(7L);
        group.setStatus("PAID");group.setSettlementAttemptId("attempt");group.setOrderPayableFee(19900L);
        Object projection=ReflectionTestUtils.invokeMethod(new OrderTransactionProjectionService(),"project",order,7L,group);
        return ReflectionTestUtils.invokeMethod(projection,"availableActions");
    }
    @SuppressWarnings("unchecked")
    private static <T> T proxy(T target,DataSourceTransactionManager manager) {
        var factory=new ProxyFactory(target);factory.setProxyTargetClass(true);
        var tx=new TransactionInterceptor();tx.setTransactionManager(manager);
        tx.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());factory.addAdvice(tx);
        return (T)factory.getProxy();
    }
}
