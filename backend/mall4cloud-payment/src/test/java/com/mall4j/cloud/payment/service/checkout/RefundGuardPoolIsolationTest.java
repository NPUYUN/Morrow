package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real bounded JDBC pools, MyBatis XML and Spring transactions; no HTTP or Seata emulator. */
class RefundGuardPoolIsolationTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refundReadCompletesWhenBothOrderConnectionsAreHeld(boolean readOnlyOrderRequest) throws Exception {
        try (var order = pool(); var payment = pool()) {
            var fixture = fixture(order, payment);
            var requests = Executors.newFixedThreadPool(2);
            var remote = Executors.newFixedThreadPool(2);
            var barrier = new CyclicBarrier(2);
            var transactions = new TransactionTemplate(new DataSourceTransactionManager(order));
            transactions.setReadOnly(readOnlyOrderRequest);
            try {
                var calls = List.of(0, 1).stream().map(i -> requests.submit(() -> transactions.execute(status -> {
                    assertEquals(1, new JdbcTemplate(order).queryForObject("SELECT 1", Integer.class));
                    try {
                        barrier.await(3, TimeUnit.SECONDS);
                        // A separate worker models the payment service's request thread.
                        return remote.submit(() -> fixture.service.hasUnresolvedRefunds(7L, "owned-group"))
                                .get(3, TimeUnit.SECONDS);
                    } catch (Exception failure) {
                        throw new IllegalStateException(failure);
                    }
                }))).toList();
                for (var call : calls) assertFalse(call.get(5, TimeUnit.SECONDS));
                assertEquals(0, fixture.reverseCalls.get());
                verifyNoInteractions(fixture.orders);
                assertTrue(order.getHikariPoolMXBean().getTotalConnections() <= 2);
                assertEquals(0, order.getHikariPoolMXBean().getThreadsAwaitingConnection());
            } finally {
                requests.shutdownNow(); remote.shutdownNow();
                assertTrue(requests.awaitTermination(5, TimeUnit.SECONDS));
                assertTrue(remote.awaitTermination(5, TimeUnit.SECONDS));
            }
        }
    }

    @Test void theFormerOrderCallbackReallyCannotBorrowAThirdConnection() throws Exception {
        try (var order = pool(); var payment = pool()) {
            var fixture = fixture(order, payment);
            try (var first = order.getConnection(); var second = order.getConnection()) {
                assertEquals(2, order.getHikariPoolMXBean().getActiveConnections());
                assertThrows(CannotGetJdbcConnectionException.class,
                        () -> fixture.orders.getCheckoutPaymentGroup("owned-group"));
                assertEquals(1, fixture.reverseCalls.get());
            }
        }
    }

    @Test void realPaymentRowsDetermineOwnershipAndUnresolvedRefunds() throws Exception {
        try (var order = pool(); var payment = pool()) {
            var fixture = fixture(order, payment);
            assertFalse(fixture.service.hasUnresolvedRefunds(7L, "owned-group"));
            var jdbc = new JdbcTemplate(payment);
            jdbc.update("INSERT INTO checkout_aftersale_refund(payment_group_id,user_id,status) VALUES('owned-group',7,'PROCESSING')");
            assertTrue(fixture.service.hasUnresolvedRefunds(7L, "owned-group"));
            assertEquals("PAYMENT_GROUP_NOT_FOUND", assertThrows(CheckoutPaymentException.class,
                    () -> fixture.service.hasUnresolvedRefunds(8L, "owned-group")).getReason());
            assertEquals("PAYMENT_GROUP_NOT_FOUND", assertThrows(CheckoutPaymentException.class,
                    () -> fixture.service.hasUnresolvedRefunds(7L, "absent-group")).getReason());
            jdbc.update("UPDATE checkout_payment_attempt SET user_id=8 WHERE payment_group_id='owned-group'");
            assertEquals("PAYMENT_GROUP_NOT_FOUND", assertThrows(CheckoutPaymentException.class,
                    () -> fixture.service.hasUnresolvedRefunds(7L, "owned-group")).getReason());
            verifyNoInteractions(fixture.orders);
        }
    }

    private record Fixture(CheckoutPaymentAttemptService service, OrderFeignClient orders, AtomicInteger reverseCalls) { }

    private Fixture fixture(HikariDataSource order, HikariDataSource payment) throws Exception {
        var jdbc = new JdbcTemplate(payment);
        jdbc.execute("CREATE TABLE checkout_payment_fence(payment_group_id VARCHAR(100) PRIMARY KEY,user_id BIGINT,fence_state VARCHAR(20),version BIGINT)");
        jdbc.execute("""
                CREATE TABLE checkout_payment_attempt(attempt_id VARCHAR(100) PRIMARY KEY,payment_group_id VARCHAR(100),
                user_id BIGINT,idempotency_key VARCHAR(100),operation_path VARCHAR(300),request_digest VARCHAR(100),
                channel VARCHAR(30),mode VARCHAR(20),pay_id BIGINT,payable_fee BIGINT,currency VARCHAR(10),status VARCHAR(30),
                provider_trade_no VARCHAR(100),failure_reason VARCHAR(100),paid_fee BIGINT,paid_at_epoch_ms BIGINT,
                expires_at_epoch_ms BIGINT,create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP)
                """);
        jdbc.execute("CREATE TABLE checkout_refund_intent(payment_group_id VARCHAR(100),user_id BIGINT,status VARCHAR(30))");
        jdbc.execute("CREATE TABLE checkout_aftersale_refund(payment_group_id VARCHAR(100),user_id BIGINT,status VARCHAR(30))");
        jdbc.update("INSERT INTO checkout_payment_fence VALUES('owned-group',7,'OPEN',1)");
        jdbc.update("INSERT INTO checkout_payment_attempt(attempt_id,payment_group_id,user_id,status) VALUES('owned-attempt','owned-group',7,'SUCCEEDED')");
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(payment);
        factory.setTransactionFactory(new SpringManagedTransactionFactory());
        factory.setMapperLocations(new ClassPathResource("mapper/CheckoutPaymentAttemptMapper.xml"));
        var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(CheckoutPaymentAttemptMapper.class);
        var orders = mock(OrderFeignClient.class);
        var reverseCalls = new AtomicInteger();
        when(orders.getCheckoutPaymentGroup("owned-group")).thenAnswer(call -> {
            reverseCalls.incrementAndGet();
            new JdbcTemplate(order).queryForObject("SELECT 1", Integer.class);
            var group = new CheckoutPaymentGroupVO();group.setPaymentGroupId("owned-group");group.setUserId(7L);
            return ServerResponseEntity.success(group);
        });
        var service = new CheckoutPaymentAttemptService();
        ReflectionTestUtils.setField(service, "attemptMapper", mapper);
        ReflectionTestUtils.setField(service, "orderFeignClient", orders);
        var advice = new TransactionInterceptor();
        advice.setTransactionManager(new DataSourceTransactionManager(payment));
        advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(service);proxy.setProxyTargetClass(true);proxy.addAdvice(advice);
        return new Fixture((CheckoutPaymentAttemptService) proxy.getProxy(), orders, reverseCalls);
    }

    private HikariDataSource pool() {
        var config = new HikariConfig();
        config.setJdbcUrl("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        config.setUsername("sa");config.setPassword("");
        config.setMaximumPoolSize(2);config.setMinimumIdle(0);config.setConnectionTimeout(500);
        config.setPoolName("r8-refund-"+UUID.randomUUID());
        return new HikariDataSource(config);
    }
}
