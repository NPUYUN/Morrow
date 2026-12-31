package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.product.dto.SkuStockLockDTO;
import com.mall4j.cloud.api.product.feign.SkuStockLockFeignClient;
import com.mall4j.cloud.common.exception.Mall4cloudException;
import com.mall4j.cloud.common.order.vo.ShopCartOrderMergerVO;
import com.mall4j.cloud.common.response.ResponseEnum;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderItem;
import com.mall4j.cloud.order.service.checkout.CheckoutException;
import com.mall4j.cloud.order.service.impl.OrderServiceImpl;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

/** The product business code must survive order rollback and remain distinct from unknown outcomes. */
class OrderServiceStockRejectionTest {
    private final OrderServiceImpl service = spy(new OrderServiceImpl());
    private final SkuStockLockFeignClient stock = mock(SkuStockLockFeignClient.class);
    private final RocketMQTemplate cancellationMessages = mock(RocketMQTemplate.class);
    private final ShopCartOrderMergerVO merger = new ShopCartOrderMergerVO();

    OrderServiceStockRejectionTest() {
        ReflectionTestUtils.setField(service, "skuStockLockFeignClient", stock);
        ReflectionTestUtils.setField(service, "orderCancelTemplate", cancellationMessages);
        doReturn(List.of(order())).when(service).saveOrder(7L, merger, CartCleanupPolicy.NONE);
    }

    @Test
    void authoritativeNotStockMapsToDefinitiveCheckoutRejectionWithoutSendingCancellationMessage() {
        when(stock.lock(anyList())).thenReturn(ServerResponseEntity.fail(ResponseEnum.NOT_STOCK));

        CheckoutException failure = assertThrows(CheckoutException.class,
                () -> service.submit(7L, merger, CartCleanupPolicy.NONE));

        assertEquals("OUT_OF_STOCK", failure.getReason());
        assertEquals("OUT_OF_STOCK", failure.getData().reason());
        verify(stock, times(1)).lock(argThat(lines -> lines.size() == 1 && expectedReservation(lines.get(0))));
        verifyNoInteractions(cancellationMessages);
    }

    @Test
    void legacySubmissionKeepsItsBusinessExceptionContract() {
        doReturn(List.of(order())).when(service).saveOrder(7L, merger, CartCleanupPolicy.DELETE_PURCHASED_ITEMS);
        when(stock.lock(anyList())).thenReturn(ServerResponseEntity.fail(ResponseEnum.NOT_STOCK));
        Mall4cloudException failure = assertThrows(Mall4cloudException.class, () -> service.submit(7L, merger));
        assertEquals(ResponseEnum.NOT_STOCK, failure.getResponseEnum());
        verify(stock, times(1)).lock(anyList());
        verifyNoInteractions(cancellationMessages);
    }

    @ParameterizedTest
    @MethodSource("ambiguousResponses")
    void missingOrUnknownRepliesNeverBecomeDefinitiveStockRejections(ServerResponseEntity<Void> response) {
        when(stock.lock(anyList())).thenReturn(response);

        RuntimeException failure = assertThrows(RuntimeException.class,
                () -> service.submit(7L, merger, CartCleanupPolicy.NONE));

        assertInstanceOf(Mall4cloudException.class, failure);
        assertFalse(failure instanceof CheckoutException);
        verify(stock, times(1)).lock(anyList());
        verifyNoInteractions(cancellationMessages);
    }

    @Test
    void transportFailureIsPropagatedWithoutASecondStockRequest() {
        var uncertain = new IllegalStateException("response lost after request");
        when(stock.lock(anyList())).thenThrow(uncertain);

        assertSame(uncertain, assertThrows(IllegalStateException.class,
                () -> service.submit(7L, merger, CartCleanupPolicy.NONE)));

        verify(stock, times(1)).lock(anyList());
        verifyNoInteractions(cancellationMessages);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void rejectionAndUnknownResponseBothRollBackAlreadySavedOrderData(boolean definitive) {
        var source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE saved_order(order_id BIGINT PRIMARY KEY, user_id BIGINT NOT NULL)");
        doAnswer(call -> {
            jdbc.update("INSERT INTO saved_order(order_id,user_id) VALUES(?,?)", 101L, 7L);
            return List.of(order());
        }).when(service).saveOrder(7L, merger, CartCleanupPolicy.NONE);
        when(stock.lock(anyList())).thenReturn(definitive
                ? ServerResponseEntity.fail(ResponseEnum.NOT_STOCK)
                : ServerResponseEntity.showFailMsg("not stock"));
        var transactions = new TransactionInterceptor();
        transactions.setTransactionManager(new DataSourceTransactionManager(source));
        transactions.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(service);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(transactions);
        OrderServiceImpl transactional = (OrderServiceImpl) proxy.getProxy();
        try {
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> transactional.submit(7L, merger, CartCleanupPolicy.NONE));

            assertEquals(definitive, failure instanceof CheckoutException);
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM saved_order", Integer.class));
            verify(stock, times(1)).lock(anyList());
            verifyNoInteractions(cancellationMessages);
        } finally {
            jdbc.execute("SHUTDOWN");
        }
    }

    private static Stream<ServerResponseEntity<Void>> ambiguousResponses() {
        return Stream.of(null, ServerResponseEntity.showFailMsg("not stock"),
                ServerResponseEntity.fail(ResponseEnum.EXCEPTION),
                ServerResponseEntity.fail("UNRECOGNIZED_STOCK_RESULT", "not stock"));
    }

    private static boolean expectedReservation(SkuStockLockDTO line) {
        return Long.valueOf(101L).equals(line.getOrderId()) && Long.valueOf(22L).equals(line.getSpuId())
                && Long.valueOf(1001L).equals(line.getSkuId()) && Integer.valueOf(1).equals(line.getCount());
    }

    private static Order order() {
        var line = new OrderItem();
        line.setOrderId(101L); line.setSpuId(22L); line.setSkuId(1001L); line.setCount(1);
        var order = new Order();
        order.setOrderId(101L); order.setUserId(7L); order.setOrderItems(List.of(line));
        return order;
    }
}
