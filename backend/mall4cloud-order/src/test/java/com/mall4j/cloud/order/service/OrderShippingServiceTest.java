package com.mall4j.cloud.order.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.dto.merchant.ShipInput;
import com.mall4j.cloud.order.mapper.CheckoutMapper;
import com.mall4j.cloud.order.mapper.AftersaleMapper;
import com.mall4j.cloud.order.mapper.MerchantOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import com.mall4j.cloud.order.mapper.ShippingIdempotency;
import com.mall4j.cloud.order.model.LogisticsCarrier;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.vo.merchant.MerchantOrderDetailVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderShippingServiceTest {
    @Mock private MerchantOrderQueryMapper queryMapper;
    @Mock private OrderShippingMapper shippingMapper;
    @Mock private OrderMapper orderMapper;
    @Mock private CheckoutMapper checkoutMapper;
    @Mock private MerchantOrderQueryService queryService;
    @Mock private ObjectMapper objectMapper;
    @Mock private PaymentRefundGuard refundGuard;
    @Mock private AftersaleMapper aftersaleMapper;
    @Mock private ConsumerMessageOutbox consumerMessages;

    @BeforeEach
    void prepareAftersaleGuardDefaults() {
        lenient().when(aftersaleMapper.insertFulfillmentGuard(anyLong())).thenReturn(1);
        lenient().when(aftersaleMapper.lockFulfillmentGuard(anyLong())).thenAnswer(call -> call.getArgument(0));
        lenient().when(aftersaleMapper.hasBlockingAftersale(anyLong())).thenReturn(false);
    }

    @Test
    void explicitlyNoLogisticsOrderStillCannotCreateAParcelShipment() {
        var identity=merchantIdentity();var input=input("1001",4);String key="no-parcel-delivery-key";
        when(queryService.requireMerchantShop(identity)).thenReturn(77L);
        when(shippingMapper.lockIdempotency(77L,88L,key)).thenReturn(idempotency(input,"PROCESSING",null));
        var order=new Order();order.setOrderId(1001L);order.setUserId(88L);order.setStatus(2);order.setIsPayed(1);order.setDeliveryType(3);
        when(queryMapper.selectOrder(1001L,77L)).thenReturn(order);
        assertEquals("ORDER_STATE_CONFLICT",assertThrows(ApiV1Exception.class,()->service().ship(identity,input,key)).getCode());
        verify(orderMapper,never()).markShippedAtVersion(anyLong(),anyLong(),anyLong());
        verify(shippingMapper,never()).insertShipment(any());
    }

    @Test
    void sameKeyRestoresTheStoredOrderDetailWithoutCreatingAnotherShipment() throws Exception {
        OrderShippingService service = service();
        UserInfoInTokenBO identity = merchantIdentity();
        ShipInput input = input("1001", 4);
        String key = "3e95f03a-6851-45c5-a06e-9b43decd8d6d";
        when(queryService.requireMerchantShop(identity)).thenReturn(77L);
        MerchantOrderDetailVO stored = new MerchantOrderDetailVO();
        ShippingIdempotency previous = idempotency(input, "SUCCEEDED", "{stored}");
        when(shippingMapper.lockIdempotency(77L, 88L, key)).thenReturn(previous);
        when(objectMapper.readValue("{stored}", MerchantOrderDetailVO.class)).thenReturn(stored);

        assertSame(stored, service.ship(identity, input, key));
        verify(shippingMapper).insertIdempotency(eq(77L), eq(88L), eq(key), eq(hash(input)));
        verify(shippingMapper, never()).insertShipment(any());
        verifyNoInteractions(queryMapper, orderMapper, checkoutMapper);
    }

    @Test
    void sameKeyWithDifferentRequestBodyConflictsBeforeAnyOrderMutation() {
        OrderShippingService service = service();
        ShipInput original = input("1001", 4);
        ShipInput changed = input("1001", 5);
        String key = "3e95f03a-6851-45c5-a06e-9b43decd8d6d";
        UserInfoInTokenBO identity = merchantIdentity();
        when(queryService.requireMerchantShop(identity)).thenReturn(77L);
        when(shippingMapper.lockIdempotency(77L, 88L, key)).thenReturn(idempotency(original, "PROCESSING", null));

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.ship(identity, changed, key));

        assertEquals("IDEMPOTENCY_CONFLICT", error.getCode());
        verifyNoInteractions(queryMapper, orderMapper, checkoutMapper);
        verify(shippingMapper, never()).insertShipment(any());
    }

    @Test
    void successfulShipUsesPaidStateVersionCasAndPersistsReplayResult() throws Exception {
        OrderShippingService service = service();
        UserInfoInTokenBO identity = merchantIdentity();
        ShipInput input = input("1001", 4);
        String key = "3e95f03a-6851-45c5-a06e-9b43decd8d6d";
        when(queryService.requireMerchantShop(identity)).thenReturn(77L);
        when(shippingMapper.lockIdempotency(77L, 88L, key)).thenReturn(idempotency(input, "PROCESSING", null));
        Order order = new Order(); order.setOrderId(1001L); order.setUserId(88L); order.setShopId(77L);
        order.setStatus(2); order.setIsPayed(1); order.setVersion(4L);
        when(queryMapper.selectOrder(1001L, 77L)).thenReturn(order);
        CheckoutPaymentGroupVO payment = new CheckoutPaymentGroupVO(); payment.setStatus("PAID");
        when(checkoutMapper.getPaymentGroupByOrder(1001L, 88L)).thenReturn(payment);
        LogisticsCarrier carrier = new LogisticsCarrier(); carrier.setCarrierCode("YTO"); carrier.setName("圆通");
        carrier.setEnabled(true); carrier.setMode("TEST"); carrier.setTrackingPattern("[A-Z0-9]{8,80}");
        when(shippingMapper.getCarrier("YTO")).thenReturn(carrier);
        when(orderMapper.markShippedAtVersion(1001L, 77L, 4L)).thenReturn(1);
        when(shippingMapper.insertShipment(any())).thenReturn(1);
        MerchantOrderDetailVO detail = new MerchantOrderDetailVO();
        when(queryService.detail(identity, "1001")).thenReturn(detail);
        when(objectMapper.writeValueAsString(detail)).thenReturn("{saved}");
        when(shippingMapper.completeIdempotency(77L, 88L, key, "{saved}")).thenReturn(1);

        assertSame(detail, service.ship(identity, input, key));
        verify(orderMapper).markShippedAtVersion(1001L, 77L, 4L);
        verify(shippingMapper).insertShipment(argThat(shipment -> "YTO".equals(shipment.getCarrierCode())
                && "YD202611290001".equals(shipment.getTrackingNumber())));
        verify(shippingMapper).completeIdempotency(77L, 88L, key, "{saved}");
    }

    @Test
    void wrongVersionOrUnpaidStateCannotPersistShipment() {
        OrderShippingService service = service();
        UserInfoInTokenBO identity = merchantIdentity();
        ShipInput input = input("1001", 4);
        String key = "3e95f03a-6851-45c5-a06e-9b43decd8d6d";
        when(queryService.requireMerchantShop(identity)).thenReturn(77L);
        when(shippingMapper.lockIdempotency(77L, 88L, key)).thenReturn(idempotency(input, "PROCESSING", null));
        Order order = new Order(); order.setOrderId(1001L); order.setUserId(88L); order.setStatus(1);
        order.setIsPayed(0); order.setVersion(3L);
        when(queryMapper.selectOrder(1001L, 77L)).thenReturn(order);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.ship(identity, input, key));

        assertEquals("ORDER_STATE_CONFLICT", error.getCode());
        verify(orderMapper, never()).markShippedAtVersion(anyLong(), anyLong(), anyLong());
        verify(shippingMapper, never()).insertShipment(any());
    }

    @Test
    void unresolvedPaymentGroupRefundBlocksShipping() {
        OrderShippingService service = service();
        UserInfoInTokenBO identity = merchantIdentity();
        ShipInput input = input("1001", 4);
        String key = "3e95f03a-6851-45c5-a06e-9b43decd8d6d";
        when(queryService.requireMerchantShop(identity)).thenReturn(77L);
        when(shippingMapper.lockIdempotency(77L, 88L, key)).thenReturn(idempotency(input, "PROCESSING", null));
        Order order = new Order(); order.setOrderId(1001L); order.setUserId(88L); order.setStatus(2);
        order.setIsPayed(1); order.setVersion(4L);
        when(queryMapper.selectOrder(1001L, 77L)).thenReturn(order);
        CheckoutPaymentGroupVO payment = new CheckoutPaymentGroupVO();
        payment.setPaymentGroupId("pg-1001"); payment.setStatus("PAID");
        when(checkoutMapper.getPaymentGroupByOrder(1001L, 88L)).thenReturn(payment);
        when(refundGuard.hasUnresolved("pg-1001", 88L)).thenReturn(true);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> service.ship(identity, input, key));

        assertEquals("ORDER_STATE_CONFLICT", error.getCode());
        verify(shippingMapper, never()).getCarrier(anyString());
        verify(shippingMapper, never()).insertShipment(any());
    }

    @Test
    void pendingAftersaleBlocksShipmentWhileTheOrderFulfillmentGuardIsLocked() {
        UserInfoInTokenBO identity=merchantIdentity();ShipInput input=input("1001",4);
        String key="3e95f03a-6851-45c5-a06e-9b43decd8d6d";
        when(queryService.requireMerchantShop(identity)).thenReturn(77L);
        when(shippingMapper.lockIdempotency(77L,88L,key)).thenReturn(idempotency(input,"PROCESSING",null));
        Order order=new Order();order.setOrderId(1001L);order.setUserId(88L);order.setShopId(77L);
        order.setStatus(2);order.setIsPayed(1);order.setVersion(4L);
        when(queryMapper.selectOrder(1001L,77L)).thenReturn(order);
        when(aftersaleMapper.hasBlockingAftersale(1001L)).thenReturn(true);

        ApiV1Exception error=assertThrows(ApiV1Exception.class,()->service().ship(identity,input,key));

        assertEquals("ORDER_STATE_CONFLICT",error.getCode());
        verify(aftersaleMapper).insertFulfillmentGuard(1001L);
        verify(aftersaleMapper).lockFulfillmentGuard(1001L);
        verify(orderMapper,never()).markShippedAtVersion(anyLong(),anyLong(),anyLong());
        verify(shippingMapper,never()).insertShipment(any());
    }

    @Test
    void rejectsCompletedOrderAndInvalidCarrierTrackingNumber() {
        OrderShippingService service = service();
        UserInfoInTokenBO identity = merchantIdentity();
        ShipInput input = input("1001", 4);
        String key = "3e95f03a-6851-45c5-a06e-9b43decd8d6d";
        when(queryService.requireMerchantShop(identity)).thenReturn(77L);
        when(shippingMapper.lockIdempotency(77L, 88L, key)).thenReturn(idempotency(input, "PROCESSING", null));
        Order completed = new Order(); completed.setOrderId(1001L); completed.setUserId(88L); completed.setStatus(5);
        completed.setIsPayed(1); completed.setVersion(4L);
        when(queryMapper.selectOrder(1001L, 77L)).thenReturn(completed);

        ApiV1Exception stateError = assertThrows(ApiV1Exception.class,
                () -> service.ship(identity, input, key));

        assertEquals("ORDER_STATE_CONFLICT", stateError.getCode());
        verify(orderMapper, never()).markShippedAtVersion(anyLong(), anyLong(), anyLong());

        reset(queryMapper, shippingMapper, orderMapper, checkoutMapper, queryService, objectMapper);
        when(queryService.requireMerchantShop(identity)).thenReturn(77L);
        when(shippingMapper.lockIdempotency(77L, 88L, key)).thenReturn(idempotency(input, "PROCESSING", null));
        Order awaitingShipment = new Order(); awaitingShipment.setOrderId(1001L); awaitingShipment.setUserId(88L);
        awaitingShipment.setShopId(77L); awaitingShipment.setStatus(2); awaitingShipment.setIsPayed(1);
        awaitingShipment.setVersion(4L);
        when(queryMapper.selectOrder(1001L, 77L)).thenReturn(awaitingShipment);
        CheckoutPaymentGroupVO paid = new CheckoutPaymentGroupVO(); paid.setStatus("PAID");
        when(checkoutMapper.getPaymentGroupByOrder(1001L, 88L)).thenReturn(paid);
        LogisticsCarrier carrier = new LogisticsCarrier(); carrier.setCarrierCode("YTO"); carrier.setEnabled(true);
        carrier.setMode("LIVE"); carrier.setTrackingPattern("VALID-[0-9]{8}");
        when(shippingMapper.getCarrier("YTO")).thenReturn(carrier);

        ApiV1Exception trackingError = assertThrows(ApiV1Exception.class,
                () -> service.ship(identity, input, key));

        assertEquals("TRACKING_INVALID", trackingError.getCode());
        assertEquals("trackingNumber", trackingError.getFieldErrors().get(0).field());
        verify(orderMapper, never()).markShippedAtVersion(anyLong(), anyLong(), anyLong());
        verify(shippingMapper, never()).insertShipment(any());
    }

    @Test
    void losingVersionCasDoesNotCreateShipment() {
        OrderShippingService service = service();
        UserInfoInTokenBO identity = merchantIdentity();
        ShipInput input = input("1001", 4);
        String key = "3e95f03a-6851-45c5-a06e-9b43decd8d6d";
        when(queryService.requireMerchantShop(identity)).thenReturn(77L);
        when(shippingMapper.lockIdempotency(77L, 88L, key)).thenReturn(idempotency(input, "PROCESSING", null));
        Order order = new Order(); order.setOrderId(1001L); order.setUserId(88L); order.setShopId(77L);
        order.setStatus(2); order.setIsPayed(1); order.setVersion(4L);
        when(queryMapper.selectOrder(1001L, 77L)).thenReturn(order);
        CheckoutPaymentGroupVO paid = new CheckoutPaymentGroupVO(); paid.setStatus("PAID");
        when(checkoutMapper.getPaymentGroupByOrder(1001L, 88L)).thenReturn(paid);
        LogisticsCarrier carrier = new LogisticsCarrier(); carrier.setCarrierCode("YTO"); carrier.setEnabled(true);
        carrier.setMode("TEST"); carrier.setTrackingPattern("[A-Z0-9]{8,80}");
        when(shippingMapper.getCarrier("YTO")).thenReturn(carrier);
        when(orderMapper.markShippedAtVersion(1001L, 77L, 4L)).thenReturn(0);

        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.ship(identity, input, key));

        assertEquals("VERSION_CONFLICT", error.getCode());
        verify(shippingMapper, never()).insertShipment(any());
        verify(shippingMapper, never()).completeIdempotency(anyLong(), anyLong(), anyString(), anyString());
    }

    private OrderShippingService service() {
        var service = new OrderShippingService(queryMapper, shippingMapper, orderMapper, checkoutMapper, queryService,
                objectMapper,refundGuard,aftersaleMapper);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"consumerMessages",consumerMessages);
        return service;
    }

    private UserInfoInTokenBO merchantIdentity() {
        UserInfoInTokenBO identity = new UserInfoInTokenBO(); identity.setUserId(88L); identity.setTenantId(77L); identity.setSysType(1);
        return identity;
    }

    private ShipInput input(String orderId, int version) {
        ShipInput input = new ShipInput(); input.setOrderId(orderId); input.setCarrierCode("YTO");
        input.setTrackingNumber("YD202611290001"); input.setVersion(version); return input;
    }

    private ShippingIdempotency idempotency(ShipInput input, String status, String result) {
        ShippingIdempotency row = new ShippingIdempotency(); row.setRequestHash(hash(input)); row.setStatus(status); row.setResultJson(result); return row;
    }

    private String hash(ShipInput input) {
        String body = input.getOrderId() + "\n" + input.getCarrierCode() + "\n" + input.getTrackingNumber() + "\n" + input.getVersion();
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
}
