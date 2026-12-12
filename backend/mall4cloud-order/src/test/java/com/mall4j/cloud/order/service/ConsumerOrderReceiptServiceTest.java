package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.app.VersionInput;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.ConsumerOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.vo.OrderShopVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConsumerOrderReceiptServiceTest {
    private static final long USER_ID = 7L;
    private static final long ORDER_ID = 900L;
    private static final long VERSION = 3L;
    private static final String PATH = "/mall4cloud_order/p/myOrder/receipt/900";
    private static final String KEY = "receipt-key-0001";

    @Mock private ConsumerOrderQueryService queryService;
    @Mock private ConsumerOrderQueryMapper queryMapper;
    @Mock private OrderMapper orderMapper;
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private ConsumerOrderDetailService detailService;
    @Mock private ConsumerMessageOutbox consumerMessages;

    private ConsumerOrderReceiptService service;
    private UserInfoInTokenBO identity;
    private VersionInput request;

    @BeforeEach
    void setUp() {
        service = new ConsumerOrderReceiptService(queryService, queryMapper, orderMapper, checkoutMapper,
                detailService, new ObjectMapper());
        org.springframework.test.util.ReflectionTestUtils.setField(service, "consumerMessages", consumerMessages);
        identity = new UserInfoInTokenBO(); identity.setUserId(USER_ID); identity.setSysType(0);
        request = new VersionInput(); request.setVersion((int) VERSION);
        when(queryService.requireConsumerUserId(identity)).thenReturn(USER_ID);
    }

    @Test
    void receiptUsesVersionCasAndReturnsTheReloadedOrderDetail() {
        CheckoutOrderOperation operation = operation("PROCESSING", null);
        when(checkoutMapper.lockOrderOperation(USER_ID, PATH, KEY)).thenReturn(operation);
        Order before = order(3, VERSION); Order after = order(5, VERSION + 1);
        when(queryMapper.selectOwnedOrderForUpdate(ORDER_ID, USER_ID)).thenReturn(before, after);
        when(orderMapper.receiptOrder(ORDER_ID, USER_ID, VERSION)).thenReturn(1);
        OrderShopVO detail = new OrderShopVO(); detail.setVersion(VERSION + 1);
        when(detailService.fromOwnedOrder(identity, after)).thenReturn(detail);
        when(checkoutMapper.completeOrderOperation(eq(USER_ID), eq(PATH), eq(KEY), anyString())).thenReturn(1);

        OrderShopVO result = service.receive(identity, "900", request, KEY);

        assertSame(detail, result);
        assertEquals(VERSION + 1, result.getVersion());
        verify(orderMapper).receiptOrder(ORDER_ID, USER_ID, VERSION);
        verify(consumerMessages).order(ORDER_ID, "RECEIVED");
        verify(detailService).fromOwnedOrder(identity, after);
    }

    @Test
    void staleVersionAndAnotherConsumersOrderAreRejectedWithoutWriting() {
        when(checkoutMapper.lockOrderOperation(USER_ID, PATH, KEY)).thenReturn(operation("PROCESSING", null));
        Order stale = order(3, VERSION + 1);
        when(queryMapper.selectOwnedOrderForUpdate(ORDER_ID, USER_ID)).thenReturn(stale);
        ApiV1Exception version = assertThrows(ApiV1Exception.class,
                () -> service.receive(identity, "900", request, KEY));
        assertEquals("VERSION_CONFLICT", version.getCode());
        verify(orderMapper, never()).receiptOrder(anyLong(), anyLong(), anyLong());

        String foreignKey = "receipt-key-0002";
        when(checkoutMapper.lockOrderOperation(USER_ID, PATH, foreignKey)).thenReturn(operation("PROCESSING", null));
        when(queryMapper.selectOwnedOrderForUpdate(ORDER_ID, USER_ID)).thenReturn(null);
        ApiV1Exception notFound = assertThrows(ApiV1Exception.class,
                () -> service.receive(identity, "900", request, foreignKey));
        assertEquals("NOT_FOUND", notFound.getCode());
        verify(orderMapper, never()).receiptOrder(anyLong(), anyLong(), anyLong());
    }

    @Test
    void legacyNoBodyReceiptUsesLockedVersionAndReplaysWithoutAnotherWrite() throws Exception {
        CheckoutOrderOperation operation = operation("PROCESSING", null);
        operation.setRequestDigest(digest("PUT\n" + PATH + "\nLEGACY_NO_BODY"));
        when(checkoutMapper.lockOrderOperation(USER_ID, PATH, KEY)).thenReturn(operation);
        Order before = order(3, VERSION); Order after = order(5, VERSION + 1);
        when(queryMapper.selectOwnedOrderForUpdate(ORDER_ID, USER_ID)).thenReturn(before, after);
        when(orderMapper.receiptOrder(ORDER_ID, USER_ID, VERSION)).thenReturn(1);
        OrderShopVO detail = new OrderShopVO(); detail.setVersion(VERSION + 1);
        when(detailService.fromOwnedOrder(identity, after)).thenReturn(detail);
        when(checkoutMapper.completeOrderOperation(eq(USER_ID), eq(PATH), eq(KEY), anyString())).thenReturn(1);

        assertEquals(VERSION + 1, service.receive(identity, "900", null, KEY).getVersion());
        operation.setStatus("COMPLETED"); operation.setResultJson(new ObjectMapper().writeValueAsString(detail));
        assertEquals(VERSION + 1, service.receive(identity, "900", null, KEY).getVersion());
        verify(orderMapper, times(1)).receiptOrder(ORDER_ID, USER_ID, VERSION);
        verify(queryMapper, times(2)).selectOwnedOrderForUpdate(ORDER_ID, USER_ID);
    }

    @Test
    void aCompletedKeyReplaysTheStoredDetailWithoutMutatingAgain() throws Exception {
        OrderShopVO detail = new OrderShopVO(); detail.setVersion(VERSION + 1);
        CheckoutOrderOperation completed = operation("COMPLETED", new ObjectMapper().writeValueAsString(detail));
        when(checkoutMapper.lockOrderOperation(USER_ID, PATH, KEY)).thenReturn(completed);

        OrderShopVO result = service.receive(identity, "900", request, KEY);

        assertEquals(VERSION + 1, result.getVersion());
        verify(queryMapper, never()).selectOwnedOrderForUpdate(anyLong(), anyLong());
        verify(orderMapper, never()).receiptOrder(anyLong(), anyLong(), anyLong());
    }

    @Test
    void receiptRejectsUnknownRequestFields() {
        request.captureUnknownField("userId", null);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.receive(identity, "900", request, null));

        assertEquals("VALIDATION_FAILED", error.getCode());
        verify(checkoutMapper, never()).insertOrderOperationIgnore(any());
    }

    private Order order(int status, long version) {
        Order order = new Order(); order.setOrderId(ORDER_ID); order.setUserId(USER_ID); order.setDeleteStatus(0);
        order.setStatus(status); order.setIsPayed(1); order.setVersion(version); return order;
    }

    private CheckoutOrderOperation operation(String status, String resultJson) {
        CheckoutOrderOperation operation = new CheckoutOrderOperation(); operation.setUserId(USER_ID);
        operation.setOperationPath(PATH); operation.setIdempotencyKey(KEY); operation.setStatus(status);
        operation.setRequestDigest(digest("PUT\n" + PATH + "\n" + VERSION)); operation.setResultJson(resultJson);
        return operation;
    }

    private String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception ex) { throw new IllegalStateException(ex); }
    }
}
