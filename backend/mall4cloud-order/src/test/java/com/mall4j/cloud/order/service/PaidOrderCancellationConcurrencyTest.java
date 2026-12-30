package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.order.dto.app.CancelOrderRequest;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.vo.app.AftersaleEligibilityVO;
import com.mall4j.cloud.order.vo.app.AftersaleVO;
import com.mall4j.cloud.order.vo.app.CancelOrderResultVO;
import io.seata.core.context.RootContext;
import io.seata.spring.annotation.GlobalLock;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real checkout SQL and Spring transactions. Seata's lock flag and the downstream services are simulated. */
class PaidOrderCancellationConcurrencyTest {
    private static final String KEY = "paid-cancel-concurrent-001";

    @Test void twelveRacingRequestsAuthorizeOneRefundAndReadTheSameOrder() throws Exception {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.order.service.MerchantMessageTestSqlFunctions.utcTimestamp'");
        jdbc.execute("""
                CREATE TABLE checkout_order_operation (
                    user_id BIGINT NOT NULL, operation_path VARCHAR(255) NOT NULL, idempotency_key VARCHAR(128) NOT NULL,
                    request_digest CHAR(64) NOT NULL, status VARCHAR(24) NOT NULL, result_json LONGTEXT,
                    update_time TIMESTAMP, PRIMARY KEY(user_id,operation_path,idempotency_key))
                """);
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("mapper/CheckoutMapper.xml"));
        var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(CheckoutMapper.class);
        var checkout = mock(CheckoutMapper.class, delegatesTo(mapper));
        int clients = 12;
        var gate = new CyclicBarrier(clients);
        // All requests must miss the optimistic read before the first insert acquires the key.
        doAnswer(call -> {
            gate.await(10, TimeUnit.SECONDS);
            return mapper.insertOrderOperationIgnore(call.getArgument(0));
        }).when(checkout).insertOrderOperationIgnore(any());
        var group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId("paid-group");
        doReturn(group).when(checkout).getPaymentGroupByOrder(2L, 3L);
        var orders = mock(ConsumerOrderQueryMapper.class);
        var order = new Order();
        order.setOrderId(2L); order.setUserId(3L); order.setVersion(4L); order.setStatus(2); order.setIsPayed(1);
        when(orders.selectOwnedOrderForUpdate(2L, 3L)).thenReturn(order);
        when(orders.selectOwnedOrder(2L, 3L)).thenReturn(order);
        var item = new OrderItem();
        item.setOrderItemId(11L); item.setCount(2);
        when(orders.selectOwnedOrderItems(List.of(2L), 3L)).thenReturn(List.of(item));
        var guard = mock(AftersaleMapper.class);
        when(guard.lockFulfillmentGuard(2L)).thenReturn(2L);
        var aftersales = mock(ConsumerAftersaleService.class);
        var eligibility = new AftersaleEligibilityVO();
        eligibility.setItems(List.of(new AftersaleEligibilityVO.Item("11", "22", "fixture", null, 16200L, 2,
                List.of("REFUND_ONLY"), false, List.of(), null)));
        when(aftersales.eligibility(any(), eq("2"))).thenReturn(eligibility);
        var after = new AftersaleVO();
        after.setAftersaleId("9"); after.setOrderId("2"); after.setStatus("REFUNDING");
        when(aftersales.apply(any(), any(), anyString())).thenReturn(after);
        when(aftersales.detail(any(), eq("9"))).thenReturn(after);
        var approval = mock(MerchantAftersaleService.class);
        var target = new PaidOrderCancellationTransaction(checkout, orders, guard, aftersales, approval, new ObjectMapper(), mock(PaidCancellationMutex.class));
        var proxy = new ProxyFactory(target);
        proxy.addAdvice((MethodInterceptor) invocation -> {
            if (!invocation.getMethod().isAnnotationPresent(GlobalLock.class)) return invocation.proceed();
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            RootContext.bindGlobalLockFlag();
            try { return invocation.proceed(); }
            finally { RootContext.unbindGlobalLockFlag(); }
        });
        var spring = new TransactionInterceptor();
        spring.setTransactionManager(new DataSourceTransactionManager(source));
        spring.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        proxy.addAdvice(spring);
        var service = new PaidOrderCancellationService((PaidOrderCancellationTransaction) proxy.getProxy());
        var executor = Executors.newFixedThreadPool(clients);
        try {
            var replies = new ArrayList<Future<CancelOrderResultVO>>();
            for (int i = 0; i < clients; i++) replies.add(executor.submit(() -> cancel(service, "取消未发货订单")));
            var expected = new CancelOrderResultVO("2", 2, null, "paid-group", false, null, "PROCESSING");
            for (var reply : replies) assertEquals(expected, reply.get(20, TimeUnit.SECONDS));
            verify(checkout, times(clients - 1)).lockOrderOperation(eq(3L), anyString(), eq(KEY));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM checkout_order_operation WHERE status='COMPLETED'", Integer.class));
            assertEquals("IDEMPOTENCY_CONFLICT", assertThrows(ApiV1Exception.class, () -> cancel(service, "修改原因")).getCode());
            // The later poll must see the refund issued asynchronously, without authorizing a second one.
            order.setVersion(5L); order.setStatus(6);
            after.setRefundId("refund-9"); after.setStatus("COMPLETED");
            assertEquals(new CancelOrderResultVO("2", 6, "refund-9", "paid-group", false, null, "COMPLETED"),
                    cancel(service, "取消未发货订单"));
            verify(aftersales, times(1)).apply(any(), any(), anyString());
            verify(approval, times(1)).approveUnshippedCancellation(9L, 3L);
            verify(checkout, times(1)).completeOrderOperation(eq(3L), anyString(), eq(KEY), anyString());
        } finally {
            executor.shutdownNow();
            jdbc.execute("SHUTDOWN");
        }
    }

    private static CancelOrderResultVO cancel(PaidOrderCancellationService service, String reason) {
        var identity = new UserInfoInTokenBO();
        identity.setUserId(3L); identity.setSysType(0);
        AuthUserContext.set(identity);
        try {
            var input = new CancelOrderRequest();
            input.setVersion(4); input.setReason(reason);
            return service.cancel(2L, input, KEY);
        } finally {
            AuthUserContext.clean();
        }
    }
}
