package com.mall4j.cloud.payment.service.checkout;

import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.bo.PayInfoBO;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.model.CheckoutPaymentFence;
import com.mall4j.cloud.payment.dto.PayInfoDTO;
import com.mall4j.cloud.payment.service.PayInfoService;
import com.mall4j.cloud.payment.vo.CheckoutPaymentAttemptVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CheckoutPaymentAttemptServiceTest {
    @Mock private CheckoutPaymentAttemptMapper attemptMapper;
    @Mock private OrderFeignClient orderFeignClient;
    @Mock private PayInfoService payInfoService;
    @Mock private PaymentAdapter paymentAdapter;
    @Mock private CheckoutPaymentSettlementService settlementService;
    @Mock private CheckoutPaymentIntentService intentService;
    @Mock private CheckoutExceptionalRefundService exceptionalRefundService;
    @InjectMocks private CheckoutPaymentAttemptService service;

    @Test void newStaleCloseDoesNotReserveARecoveryKey() {
        var current=group();current.setVersion(2L);
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(current));
        var request=new com.mall4j.cloud.payment.dto.CheckoutPaymentGroupCloseRequest();request.setVersion(1L);request.setReason("resume");
        var error=assertThrows(CheckoutPaymentException.class,()->service.close(7L,"group","close-original-12345678",request));
        assertEquals("VERSION_CONFLICT",error.getReason());
        verify(attemptMapper,never()).insertOperationIgnore(any(),any(),any(),any());
        verifyNoInteractions(intentService,paymentAdapter);
    }

    @Test void originalCloseRecoversAfterItsFreezeAdvancedTheVersion() throws Exception {
        var current=group();current.setVersion(2L);current.setStatus("FROZEN");
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(current));
        String path="/mall4cloud_payment/a/payment/groups/group/close",key="close-original-12345678";
        String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(
                ("POST\n"+path+"\n{\"version\":1,\"reason\":\"resume\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        when(attemptMapper.getOperationDigest(7L,path,key)).thenReturn(digest);
        when(intentService.freezeFence(7L,current)).thenReturn("FROZEN");
        org.springframework.test.util.ReflectionTestUtils.setField(service,"objectMapper",new com.fasterxml.jackson.databind.ObjectMapper());
        var request=new com.mall4j.cloud.payment.dto.CheckoutPaymentGroupCloseRequest();request.setVersion(1L);request.setReason("resume");
        var result=service.close(7L,"group",key,request);
        assertEquals("CLOSED",result.status());assertTrue(result.canRequote());
        verify(attemptMapper).completeOperation(eq(7L),eq(path),eq(key),anyString());
        verify(attemptMapper,never()).insertOperationIgnore(any(),any(),any(),any());
    }

    @Test void refundGuardReadsOnlyTheOwnedGroupsRefundLedger() {
        var fence=new CheckoutPaymentFence();fence.setPaymentGroupId("group");fence.setUserId(7L);
        when(attemptMapper.getFence("group")).thenReturn(fence);
        when(attemptMapper.hasUnresolvedRefundIntent("group",7L)).thenReturn(true,false);
        assertTrue(service.hasUnresolvedRefunds(7L,"group"));
        assertFalse(service.hasUnresolvedRefunds(7L,"group"));
        verify(attemptMapper,times(2)).hasUnresolvedRefundIntent("group",7L);
        verifyNoInteractions(orderFeignClient,paymentAdapter,settlementService);
    }
    @Test void anotherOwnerCannotReadRefundState() {
        var fence=new CheckoutPaymentFence();fence.setPaymentGroupId("group");fence.setUserId(8L);
        when(attemptMapper.getFence("group")).thenReturn(fence);
        assertEquals("PAYMENT_GROUP_NOT_FOUND",assertThrows(CheckoutPaymentException.class,()->service.hasUnresolvedRefunds(7L,"group")).getReason());
        verify(attemptMapper,never()).hasUnresolvedRefundIntent(anyString(),anyLong());
        verifyNoInteractions(orderFeignClient);
    }

    @Test void persistedLegacyAttemptCanAuthorizeTheRefundReadWithoutAnOrderCallback() {
        var attempt=new CheckoutPaymentAttempt();attempt.setPaymentGroupId("group");attempt.setUserId(7L);
        when(attemptMapper.getLatestByGroup("group")).thenReturn(attempt);
        assertFalse(service.hasUnresolvedRefunds(7L,"group"));
        verify(attemptMapper).hasUnresolvedRefundIntent("group",7L);
        verifyNoInteractions(orderFeignClient,paymentAdapter);
    }

    @Test void absentOrContradictoryLocalOwnershipNeverReturnsAnAllClear() {
        assertEquals("PAYMENT_GROUP_NOT_FOUND",assertThrows(CheckoutPaymentException.class,()->service.hasUnresolvedRefunds(7L,"group")).getReason());
        var fence=new CheckoutPaymentFence();fence.setPaymentGroupId("group");fence.setUserId(7L);
        var attempt=new CheckoutPaymentAttempt();attempt.setPaymentGroupId("group");attempt.setUserId(8L);
        when(attemptMapper.getFence("group")).thenReturn(fence);
        when(attemptMapper.getLatestByGroup("group")).thenReturn(attempt);
        assertEquals("PAYMENT_GROUP_NOT_FOUND",assertThrows(CheckoutPaymentException.class,()->service.hasUnresolvedRefunds(7L,"group")).getReason());
        attempt.setUserId(7L);attempt.setPaymentGroupId("different-group");
        assertEquals("PAYMENT_GROUP_NOT_FOUND",assertThrows(CheckoutPaymentException.class,()->service.hasUnresolvedRefunds(7L,"group")).getReason());
        verify(attemptMapper,never()).hasUnresolvedRefundIntent(anyString(),anyLong());
        verifyNoInteractions(orderFeignClient);
    }

    @Test
    void failedAttemptCanBeRetriedWithANewIdempotencyKey() {
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(group()));
        when(paymentAdapter.supports("ALIPAY", "TEST")).thenReturn(true);
        when(paymentAdapter.mode()).thenReturn("TEST");
        when(paymentAdapter.create(any())).thenReturn(
                new PaymentProviderResult("FAILED", "CNY", null, "declined-1", null, "declined"),
                new PaymentProviderResult("PENDING", "CNY", null, "pending-2", null, null));
        Map<String, CheckoutPaymentAttempt> reserved = new ConcurrentHashMap<>();
        AtomicInteger dispatch = new AtomicInteger();
        when(intentService.reserve(any(), any())).thenAnswer(invocation -> {
            CheckoutPaymentAttempt attempt = invocation.getArgument(0);
            reserved.put(attempt.getAttemptId(), attempt);
            return attempt;
        });
        when(intentService.dispatch(anyString(), eq(7L))).thenAnswer(invocation -> {
            CheckoutPaymentAttempt attempt = reserved.get(invocation.getArgument(0));
            PaymentProviderResult result = paymentAdapter.create(attempt);
            attempt.setStatus(result.status());
            attempt.setFailureReason(result.failureReason());
            attempt.setProviderTradeNo(result.providerTradeNo());
            return attempt;
        });
        when(payInfoService.pay(eq(7L), any())).thenReturn(payInfo(400L), payInfo(401L));

        CheckoutPaymentAttemptVO failed = service.create(7L, "group", "failed-key-12345678", "ALIPAY", null);
        CheckoutPaymentAttemptVO retry = service.create(7L, "group", "retry-key-123456789", "ALIPAY", null);

        assertEquals("FAILED", failed.status());
        assertEquals("PENDING", retry.status());
        verify(paymentAdapter, times(2)).create(any());
        verify(payInfoService, times(2)).pay(eq(7L), argThat((PayInfoDTO dto) -> dto.getOrderIds().equals(List.of(101L, 202L))));
    }

    @Test
    void unknownAttemptIsQueriedAgainAndRemainsUnknownUntilProviderResolvesIt() {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("attempt-unknown");
        attempt.setPaymentGroupId("group");
        attempt.setUserId(7L);
        attempt.setPayableFee(900L);
        attempt.setStatus("UNKNOWN");
        attempt.setExpiresAtEpochMs(Instant.now().plusSeconds(100).toEpochMilli());
        when(attemptMapper.getById("attempt-unknown", 7L)).thenReturn(attempt);
        when(paymentAdapter.query(attempt)).thenReturn(new PaymentProviderResult("UNKNOWN", null, null, null, null, "unresolved"));

        CheckoutPaymentAttemptVO result = service.getAttempt(7L, "attempt-unknown");

        assertEquals("UNKNOWN", result.status());
        verify(paymentAdapter).query(attempt);
        verify(settlementService).apply(attempt, new PaymentProviderResult("UNKNOWN", null, null, null, null, "unresolved"));
    }

    @Test
    void reconciledFailedAttemptReleasesFrozenFenceForRetry() {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("attempt-unknown");
        attempt.setPaymentGroupId("group");
        attempt.setUserId(7L);
        attempt.setPayableFee(900L);
        attempt.setStatus("UNKNOWN");
        attempt.setExpiresAtEpochMs(Instant.now().plusSeconds(100).toEpochMilli());
        CheckoutPaymentAttempt failed = new CheckoutPaymentAttempt();
        failed.setAttemptId("attempt-unknown");
        failed.setPaymentGroupId("group");
        failed.setUserId(7L);
        failed.setPayableFee(900L);
        failed.setStatus("FAILED");
        failed.setFailureReason("declined");
        CheckoutPaymentGroupVO current = group();
        when(attemptMapper.getById("attempt-unknown", 7L)).thenReturn(attempt, failed);
        when(paymentAdapter.query(attempt)).thenReturn(new PaymentProviderResult("FAILED", "CNY", null, null, null, "declined"));
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(current));
        when(attemptMapper.listOpenByGroup("group")).thenReturn(List.of());

        CheckoutPaymentAttemptVO result = service.getAttempt(7L, "attempt-unknown");

        assertEquals("FAILED", result.status());
        verify(intentService).resumeFence(7L, current);
    }

    @Test
    void groupStatusesAreProjectedToThePublicFrontendVocabulary() {
        CheckoutPaymentGroupVO open = group();
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(open));

        assertEquals("PENDING", service.getGroup(7L, "group").status());

        open.setStatus("PAID");
        assertEquals("SUCCEEDED", service.getGroup(7L, "group").status());
        open.setStatus("REPLACED");
        assertEquals("CLOSED", service.getGroup(7L, "group").status());
    }

    @Test
    void frozenGroupNeverLeaksAnInternalStateOrAllowsAnotherPayment() {
        CheckoutPaymentGroupVO frozen = group();
        frozen.setStatus("FROZEN");
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(frozen));
        when(attemptMapper.listOpenByGroup("group")).thenReturn(List.of());

        assertEquals("PROCESSING", service.getGroup(7L, "group").status());
    }

    @Test
    void databaseOpenSlotCollisionWithAnotherKeyReturnsRecoverableInProgress() {
        String path = "/mall4cloud_payment/a/payment/groups/group/attempts";
        when(attemptMapper.getByKey(7L, path, "second-key-123456789")).thenReturn(null);
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(group()));
        when(paymentAdapter.supports("ALIPAY", "TEST")).thenReturn(true);
        when(paymentAdapter.mode()).thenReturn("TEST");
        when(payInfoService.pay(eq(7L), any())).thenReturn(payInfo(402L));
        when(intentService.reserve(any(), any())).thenThrow(new CheckoutPaymentException("PAYMENT_IN_PROGRESS", "open slot busy"));

        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class,
                () -> service.create(7L, "group", "second-key-123456789", "ALIPAY", null));

        assertEquals("PAYMENT_IN_PROGRESS", error.getReason());
        verify(paymentAdapter, never()).create(any());
    }

    @Test
    void unresolvedGroupAttemptBlocksANewPaymentIntentBeforeCreatingPayInfo() {
        String path = "/mall4cloud_payment/a/payment/groups/group/attempts";
        when(attemptMapper.getByKey(7L, path, "new-key-for-unknown-12345")).thenReturn(null);
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(group()));
        when(attemptMapper.countOpenByGroup("group")).thenReturn(1);

        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class,
                () -> service.create(7L, "group", "new-key-for-unknown-12345", "ALIPAY", null));

        assertEquals("PAYMENT_IN_PROGRESS", error.getReason());
        verify(payInfoService, never()).pay(eq(7L), any());
        verify(intentService, never()).reserve(any(), any());
        verify(paymentAdapter, never()).create(any());
    }

    @Test
    void succeededAttemptWithUnconfirmedGroupCannotStartAnotherAttempt() {
        String path = "/mall4cloud_payment/a/payment/groups/group/attempts";
        CheckoutPaymentAttempt prior = new CheckoutPaymentAttempt();
        prior.setAttemptId("prior-success");
        prior.setPaymentGroupId("group");
        prior.setUserId(7L);
        prior.setStatus("SUCCEEDED");
        when(attemptMapper.getByKey(7L, path, "new-key-after-success-12345")).thenReturn(null);
        when(orderFeignClient.getCheckoutPaymentGroup("group")).thenReturn(ServerResponseEntity.success(group()));
        when(attemptMapper.getLatestByGroup("group")).thenReturn(prior);

        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class,
                () -> service.create(7L, "group", "new-key-after-success-12345", "ALIPAY", null));

        assertEquals("PAYMENT_IN_PROGRESS", error.getReason());
        verify(payInfoService, never()).pay(eq(7L), any());
        verify(intentService, never()).reserve(any(), any());
        verify(paymentAdapter, never()).create(any());
    }

    private CheckoutPaymentGroupVO group() {
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId("group");
        group.setUserId(7L);
        group.setStatus("OPEN");
        group.setPayableFee(900L);
        group.setExpiresAtEpochMs(Instant.now().plusSeconds(1200).toEpochMilli());
        group.setOrderIds(List.of(101L, 202L));
        return group;
    }

    private PayInfoBO payInfo(long payId) {
        PayInfoBO info = new PayInfoBO();
        info.setPayId(payId);
        info.setPayAmount(900L);
        return info;
    }

}
