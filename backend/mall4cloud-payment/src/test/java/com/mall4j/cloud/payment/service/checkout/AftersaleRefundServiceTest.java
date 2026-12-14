package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.constant.SysTypeEnum;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.order.dto.AftersaleRefundAuthorizationQueryDTO;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.api.order.feign.OrderRefundFeignClient;
import com.mall4j.cloud.api.order.vo.AftersaleRefundAuthorizationVO;
import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.mapper.AftersaleRefundMapper;
import com.mall4j.cloud.payment.mapper.CheckoutPaymentAttemptMapper;
import com.mall4j.cloud.payment.model.AftersaleRefund;
import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AftersaleRefundServiceTest {
    @Mock private AftersaleRefundLedger ledger;
    @Mock private AftersaleRefundMapper refundMapper;
    @Mock private CheckoutPaymentAttemptMapper attemptMapper;
    @Mock private OrderFeignClient orderFeignClient;
    @Mock private OrderRefundFeignClient orderRefundFeignClient;
    @Mock private SegmentFeignClient segmentFeignClient;
    @Mock private PaymentAdapter paymentAdapter;
    @Mock private ObjectMapper objectMapper;

    private AftersaleRefundService service;

    @BeforeEach
    void setUp() {
        service = new AftersaleRefundService();
        ReflectionTestUtils.setField(service, "ledger", ledger);
        ReflectionTestUtils.setField(service, "refundMapper", refundMapper);
        ReflectionTestUtils.setField(service, "attemptMapper", attemptMapper);
        ReflectionTestUtils.setField(service, "orderFeignClient", orderFeignClient);
        ReflectionTestUtils.setField(service, "orderRefundFeignClient", orderRefundFeignClient);
        ReflectionTestUtils.setField(service, "segmentFeignClient", segmentFeignClient);
        ReflectionTestUtils.setField(service, "paymentAdapter", paymentAdapter);
        ReflectionTestUtils.setField(service, "objectMapper", objectMapper);
    }

    @Test
    void unknownMerchantRecoveryOnlyQueriesOriginalRefundAndNeverDispatchesAnotherRefund() throws Exception {
        String path = "/mall4cloud_payment/m/refunds/9301/retry";
        String key = "merchant-retry-key-0001";
        String digest = sha256("POST\n" + path + "\n{\"version\":1}");
        AtomicInteger digestReads = new AtomicInteger();
        when(attemptMapper.getOperationDigest(88L, path, key)).thenAnswer(invocation ->
                digestReads.getAndIncrement() == 0 ? null : digest);
        AftersaleRefund current = refund("UNKNOWN", 1L);
        when(ledger.get("9301")).thenReturn(current);
        CheckoutPaymentAttempt attempt = originalAttempt();
        when(attemptMapper.getByIdInternal("attempt-1")).thenReturn(attempt);
        when(paymentAdapter.supports("ALIPAY", "TEST")).thenReturn(true);
        when(paymentAdapter.queryRefund(attempt, "9301", 125L, "CNY"))
                .thenReturn(new PaymentProviderResult("UNKNOWN", null, null, null, null, "timeout"));
        when(ledger.transition(eq("9301"), eq("UNKNOWN"), isNull(),
                eq("渠道退款结果暂不可用，请继续查询原退款单"), eq(false))).thenReturn(current);
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(88L); identity.setTenantId(77L); identity.setSysType(SysTypeEnum.MULTISHOP.value());

        var response = service.retry(identity, "9301", 1L, key);

        assertEquals("UNKNOWN", response.status());
        verify(paymentAdapter).queryRefund(attempt, "9301", 125L, "CNY");
        verify(paymentAdapter, never()).refund(attempt, "9301", 125L, "CNY");
        verify(paymentAdapter, never()).refund(attempt, "9301");
    }

    @Test
    void successfulCallbackWinningBeforeRetryDispatchPreventsAnotherChannelRefund() throws Exception {
        String path = "/mall4cloud_payment/m/refunds/9301/retry";
        String key = "merchant-retry-key-0002";
        String digest = sha256("POST\n" + path + "\n{\"version\":1}");
        when(attemptMapper.getOperationDigest(7001L, path, key)).thenReturn(digest);
        when(attemptMapper.getOperationResult(7001L, path, key)).thenReturn(null);
        AftersaleRefund failed = refund("FAILED", 1L);
        failed.setProviderRefundId("provider-refund-9301");
        when(ledger.get("9301")).thenReturn(failed);
        CheckoutPaymentAttempt attempt = originalAttempt();
        when(attemptMapper.getByIdInternal("attempt-1")).thenReturn(attempt);
        when(paymentAdapter.supports("ALIPAY", "TEST")).thenReturn(true);
        when(paymentAdapter.queryRefund(attempt, "9301", 125L, "CNY"))
                .thenReturn(new PaymentProviderResult("FAILED", "CNY", 125L,
                        "provider-refund-9301", null, "declined"));
        when(ledger.transition(eq("9301"), eq("FAILED"), eq("provider-refund-9301"), anyString(), eq(false)))
                .thenReturn(failed);
        AftersaleRefund succeeded = refund("SUCCEEDED", 3L);
        succeeded.setProviderRefundId("provider-refund-9301");
        // A verified success callback commits after the query but before the retry claim.
        when(ledger.markRetrying("9301", 1L)).thenReturn(succeeded);
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");
        when(attemptMapper.completeOperation(7001L, path, key, "{}")).thenReturn(1);
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(7001L); identity.setTenantId(77L); identity.setSysType(SysTypeEnum.MULTISHOP.value());

        var response = service.retry(identity, "9301", 1L, key);

        assertEquals("SUCCEEDED", response.status());
        verify(paymentAdapter, never()).refund(attempt, "9301", 125L, "CNY");
        verify(paymentAdapter, never()).refund(attempt, "9301");
    }

    @Test
    void definitiveFailureRetriesOnlyTheSameRefundIdAndCompletedKeyReplayDoesNotDispatchAgain() throws Exception {
        String path = "/mall4cloud_payment/m/refunds/9301/retry";
        String key = "merchant-retry-key-0003";
        String digest = sha256("POST\n" + path + "\n{\"version\":1}");
        when(attemptMapper.getOperationDigest(7001L, path, key)).thenReturn(digest);
        when(attemptMapper.getOperationResult(7001L, path, key)).thenReturn(null, "{}");
        AftersaleRefund failed = refund("FAILED", 1L);
        failed.setProviderRefundId("provider-refund-9301");
        AftersaleRefund processing = refund("PROCESSING", 2L);
        processing.setProviderRefundId("provider-refund-9301");
        AftersaleRefund succeeded = refund("SUCCEEDED", 3L);
        succeeded.setProviderRefundId("provider-refund-9301");
        when(ledger.get("9301")).thenReturn(failed, failed, succeeded);
        CheckoutPaymentAttempt attempt = originalAttempt();
        when(attemptMapper.getByIdInternal("attempt-1")).thenReturn(attempt);
        when(paymentAdapter.supports("ALIPAY", "TEST")).thenReturn(true);
        when(paymentAdapter.queryRefund(attempt, "9301", 125L, "CNY"))
                .thenReturn(new PaymentProviderResult("FAILED", "CNY", 125L, "provider-refund-9301", null, "declined"));
        when(ledger.transition(eq("9301"), eq("FAILED"), eq("provider-refund-9301"), anyString(), eq(false)))
                .thenReturn(failed);
        when(ledger.markRetrying("9301", 1L)).thenReturn(processing);
        when(paymentAdapter.refund(attempt, "9301", 125L, "CNY"))
                .thenReturn(new PaymentProviderResult("SUCCEEDED", "CNY", 125L, "provider-refund-9301", null, null));
        when(ledger.transition("9301", "SUCCEEDED", "provider-refund-9301", null, false)).thenReturn(succeeded);
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");
        when(attemptMapper.completeOperation(7001L, path, key, "{}")).thenReturn(1);
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(7001L); identity.setTenantId(77L); identity.setSysType(SysTypeEnum.MULTISHOP.value());

        assertEquals("SUCCEEDED", service.retry(identity, "9301", 1L, key).status());
        assertEquals("SUCCEEDED", service.retry(identity, "9301", 1L, key).status());

        verify(paymentAdapter).refund(attempt, "9301", 125L, "CNY");
        verify(paymentAdapter).queryRefund(attempt, "9301", 125L, "CNY");
        verify(paymentAdapter, never()).refund(attempt, "9301");
    }

    @Test
    void approvedSuborderRefundDispatchesOnlyTheAuthorizedPartialAmount() throws Exception {
        AftersaleRefundAuthorizationVO authorization = new AftersaleRefundAuthorizationVO("auth-1",
                "aftersale:9201", "APPROVED", "9201", 3L, 7001L, 3001L, 9001L,
                "group-1", "attempt-1", 500L,
                List.of(new AftersaleRefundAuthorizationVO.Line(9101L, 1, 125L)),
                0L, 125L, "CNY", true, true, Instant.parse("2026-12-02T02:00:00Z"));
        when(paymentAdapter.enabled()).thenReturn(true);
        when(paymentAdapter.supports("ALIPAY", "TEST")).thenReturn(true);
        when(orderRefundFeignClient.getRefundAuthorization(any(AftersaleRefundAuthorizationQueryDTO.class)))
                .thenReturn(ServerResponseEntity.success(authorization));
        CheckoutPaymentGroupVO group = new CheckoutPaymentGroupVO();
        group.setPaymentGroupId("group-1"); group.setUserId(7001L); group.setStatus("PAID");
        group.setSettlementAttemptId("attempt-1"); group.setOrderIds(List.of(9001L));
        group.setOrderPayableFee(500L); group.setPayableFee(500L);
        when(orderFeignClient.getCheckoutPaymentGroupByOrder(9001L, 7001L))
                .thenReturn(ServerResponseEntity.success(group));
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("attempt-1"); attempt.setPaymentGroupId("group-1"); attempt.setUserId(7001L);
        attempt.setStatus("SUCCEEDED"); attempt.setCurrency("CNY"); attempt.setPaidFee(500L);
        attempt.setPayableFee(500L); attempt.setChannel("ALIPAY"); attempt.setMode("TEST");
        when(attemptMapper.getByIdInternal("attempt-1")).thenReturn(attempt);
        when(segmentFeignClient.getSegmentId("mall4cloud-payment-aftersale-refund"))
                .thenReturn(ServerResponseEntity.success(9301L));
        when(refundMapper.getByRefundId("9301")).thenReturn(null);
        when(attemptMapper.getRefundById("9301")).thenReturn(null);
        when(objectMapper.writeValueAsString(authorization)).thenReturn("{\"authorizationId\":\"auth-1\"}");
        AftersaleRefund pending = refund("PENDING", 1L);
        pending.setRefundId("9301"); pending.setAmountFee(125L); pending.setOrderPayableFee(500L);
        when(ledger.reserve(any())).thenAnswer(invocation -> {
            AftersaleRefund reserved = invocation.getArgument(0);
            assertEquals(125L, reserved.getAmountFee());
            assertEquals("attempt-1", reserved.getAttemptId());
            return new AftersaleRefundLedger.Reservation(pending, true);
        });
        AftersaleRefund succeeded = refund("SUCCEEDED", 2L);
        succeeded.setRefundId("9301"); succeeded.setAmountFee(125L); succeeded.setOrderPayableFee(500L);
        succeeded.setProviderRefundId("provider-refund-9301");
        when(paymentAdapter.refund(attempt, "9301", 125L, "CNY"))
                .thenReturn(new PaymentProviderResult("SUCCEEDED", "CNY", 125L,
                        "provider-refund-9301", null, null));
        when(ledger.transition("9301", "SUCCEEDED", "provider-refund-9301", null, false)).thenReturn(succeeded);

        var response = service.createOrRecover("aftersale:9201", "auth-1");

        assertEquals(125L, response.amountFee());
        assertEquals("SUCCEEDED", response.status());
        verify(paymentAdapter).refund(attempt, "9301", 125L, "CNY");
        verify(paymentAdapter, never()).refund(attempt, "9301");
        var ordered = inOrder(ledger, paymentAdapter);
        ordered.verify(ledger).reserve(any());
        ordered.verify(paymentAdapter).refund(attempt, "9301", 125L, "CNY");
    }

    @Test
    void backgroundRecoveryQueriesThePersistedUnknownRefundWithoutDispatchingAnyMoney() {
        AftersaleRefund current = refund("UNKNOWN", 1L);
        AftersaleRefund succeeded = refund("SUCCEEDED", 2L);
        CheckoutPaymentAttempt attempt = originalAttempt();
        when(refundMapper.listUnresolvedRefunds(100)).thenReturn(List.of(current));
        when(ledger.get("9301")).thenReturn(current);
        when(attemptMapper.getByIdInternal("attempt-1")).thenReturn(attempt);
        when(paymentAdapter.supports("ALIPAY", "TEST")).thenReturn(true);
        when(paymentAdapter.queryRefund(attempt, "9301", 125L, "CNY"))
                .thenReturn(new PaymentProviderResult("SUCCEEDED", "CNY", 125L, "provider-9301", null, null));
        when(ledger.transition("9301", "SUCCEEDED", "provider-9301", null, false)).thenReturn(succeeded);

        service.recoverUnresolved();

        verify(ledger).transition("9301", "SUCCEEDED", "provider-9301", null, false);
        verify(paymentAdapter, never()).refund(any(), anyString(), anyLong(), anyString());
        verify(paymentAdapter, never()).refund(any(), anyString());
    }

    @Test
    void recoveryRechecksTerminalStateBeforeCallingTheProvider() {
        AftersaleRefund candidate = refund("UNKNOWN", 1L);
        when(refundMapper.listUnresolvedRefunds(100)).thenReturn(List.of(candidate));
        when(ledger.get("9301")).thenReturn(refund("SUCCEEDED", 2L));

        service.recoverUnresolved();

        verify(paymentAdapter, never()).queryRefund(any(), anyString(), anyLong(), anyString());
        verify(paymentAdapter, never()).refund(any(), anyString(), anyLong(), anyString());
    }

    @Test
    void providerSuccessWithTheWrongAmountStaysUnknownAndDoesNotBindTheUntrustedReference() {
        AftersaleRefund current = refund("UNKNOWN", 1L);
        when(ledger.get("9301")).thenReturn(current);
        CheckoutPaymentAttempt attempt = originalAttempt();
        when(attemptMapper.getByIdInternal("attempt-1")).thenReturn(attempt);
        when(paymentAdapter.supports("ALIPAY", "TEST")).thenReturn(true);
        when(paymentAdapter.queryRefund(attempt, "9301", 125L, "CNY"))
                .thenReturn(new PaymentProviderResult("SUCCEEDED", "CNY", 500L, "wrong-provider-refund", null, null));
        when(ledger.transition(eq("9301"), eq("UNKNOWN"), isNull(), anyString(), eq(false))).thenReturn(current);

        assertEquals("UNKNOWN", service.getInternal("9301").status());
        verify(ledger, never()).transition(anyString(), eq("SUCCEEDED"), any(), any(), eq(false));
    }

    @Test
    void recoveryNeverSwitchesToAnotherChannelThanThePersistedOriginalAttempt() {
        AftersaleRefund current = refund("UNKNOWN", 1L);
        when(ledger.get("9301")).thenReturn(current);
        CheckoutPaymentAttempt attempt = originalAttempt();
        attempt.setChannel("WECHAT");
        when(attemptMapper.getByIdInternal("attempt-1")).thenReturn(attempt);
        when(ledger.transition(eq("9301"), eq("UNKNOWN"), isNull(), anyString(), eq(false))).thenReturn(current);

        assertEquals("UNKNOWN", service.getInternal("9301").status());
        verify(paymentAdapter, never()).queryRefund(any(), anyString(), anyLong(), anyString());
    }

    @Test
    void consumerCannotQueryAnotherUsersRefundOrAdvanceItsProviderState() {
        when(ledger.get("9301")).thenReturn(refund("UNKNOWN", 1L));
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(7002L); identity.setSysType(SysTypeEnum.ORDINARY.value());

        CheckoutPaymentException error = assertThrows(CheckoutPaymentException.class, () -> service.getMine(identity, "9301"));

        assertEquals("PAYMENT_ATTEMPT_NOT_FOUND", error.getReason());
        verify(paymentAdapter, never()).queryRefund(any(), anyString(), anyLong(), anyString());
    }

    @Test
    void merchantReadRequiresMerchantIdentityAndConcreteTenantBeforeLedgerLookup() {
        for (Integer system : List.of(SysTypeEnum.ORDINARY.value(), SysTypeEnum.PLATFORM.value())) {
            UserInfoInTokenBO identity = new UserInfoInTokenBO();
            identity.setUserId(88L); identity.setTenantId(77L); identity.setSysType(system);
            assertEquals("FORBIDDEN", assertThrows(CheckoutPaymentException.class,
                    () -> service.getMerchant(identity, "9301")).getReason());
        }
        UserInfoInTokenBO noTenant = new UserInfoInTokenBO();
        noTenant.setUserId(88L); noTenant.setSysType(SysTypeEnum.MULTISHOP.value());
        assertEquals("FORBIDDEN", assertThrows(CheckoutPaymentException.class,
                () -> service.getMerchant(noTenant, "9301")).getReason());
        verify(ledger, never()).get(anyString());
    }

    @Test
    void merchantForeignAndMissingRefundsAreNotFoundWithoutProviderLookup() {
        UserInfoInTokenBO merchant = new UserInfoInTokenBO();
        merchant.setUserId(88L); merchant.setTenantId(78L); merchant.setSysType(SysTypeEnum.MULTISHOP.value());
        when(ledger.get("9301")).thenReturn(refund("UNKNOWN", 1L));
        assertEquals("PAYMENT_ATTEMPT_NOT_FOUND", assertThrows(CheckoutPaymentException.class,
                () -> service.getMerchant(merchant, "9301")).getReason());
        assertEquals("PAYMENT_ATTEMPT_NOT_FOUND", assertThrows(CheckoutPaymentException.class,
                () -> service.getMerchant(merchant, "9302")).getReason());
        verify(paymentAdapter, never()).queryRefund(any(), anyString(), anyLong(), anyString());
        verify(paymentAdapter, never()).refund(any(), anyString(), anyLong(), anyString());
    }

    @Test
    void merchantUnknownReadQueriesOriginalRefundWithoutIssuingARefund() {
        UserInfoInTokenBO merchant = new UserInfoInTokenBO();
        merchant.setUserId(88L); merchant.setTenantId(77L); merchant.setSysType(SysTypeEnum.MULTISHOP.value());
        AftersaleRefund current = refund("UNKNOWN", 1L);
        when(ledger.get("9301")).thenReturn(current);
        CheckoutPaymentAttempt attempt = originalAttempt();
        when(attemptMapper.getByIdInternal("attempt-1")).thenReturn(attempt);
        when(paymentAdapter.supports("ALIPAY", "TEST")).thenReturn(true);
        when(paymentAdapter.queryRefund(attempt, "9301", 125L, "CNY"))
                .thenReturn(new PaymentProviderResult("UNKNOWN", null, null, null, null, "timeout"));
        when(ledger.transition(eq("9301"), eq("UNKNOWN"), isNull(), anyString(), eq(false))).thenReturn(current);
        var result = service.getMerchant(merchant, "9301");
        assertEquals("9301", result.refundId());
        assertEquals("UNKNOWN", result.status());
        assertEquals(125L, result.amountFee());
        verify(paymentAdapter).queryRefund(attempt, "9301", 125L, "CNY");
        verify(paymentAdapter, never()).refund(any(), anyString(), anyLong(), anyString());
    }

    private CheckoutPaymentAttempt originalAttempt() {
        CheckoutPaymentAttempt attempt = new CheckoutPaymentAttempt();
        attempt.setAttemptId("attempt-1"); attempt.setChannel("ALIPAY"); attempt.setMode("TEST");
        attempt.setPaymentGroupId("group-1"); attempt.setUserId(7001L);
        attempt.setStatus("SUCCEEDED"); attempt.setCurrency("CNY");
        attempt.setPaidFee(500L); attempt.setPayableFee(500L);
        return attempt;
    }

    @Test
    void marketingRefundKeepsConfirmedCashVisibleWhileRightsAreUnknown() {
        UserInfoInTokenBO merchant=new UserInfoInTokenBO();merchant.setUserId(88L);merchant.setTenantId(77L);merchant.setSysType(1);
        AftersaleRefund current=refund("SUCCEEDED",2L);current.setPureCashOnly(false);
        when(ledger.get("9301")).thenReturn(current);
        when(orderRefundFeignClient.getMarketingRefundResult("9301",7001L)).thenThrow(new RuntimeException("network"));
        var result=service.getMerchant(merchant,"9301");
        assertEquals("SUCCEEDED",result.status());assertEquals("UNKNOWN",result.marketingCompensationStatus());
        org.junit.jupiter.api.Assertions.assertNull(result.refundedPoints());
        org.junit.jupiter.api.Assertions.assertNull(result.reversedRewardPoints());
        org.junit.jupiter.api.Assertions.assertNull(result.returnedCouponIds());
        verify(paymentAdapter,never()).refund(any(),anyString(),anyLong(),anyString());
    }

    @Test
    void marketingRefundReadsActualCompensationInsteadOfInventingZeroTotals() {
        UserInfoInTokenBO merchant=new UserInfoInTokenBO();merchant.setUserId(88L);merchant.setTenantId(77L);merchant.setSysType(1);
        AftersaleRefund current=refund("SUCCEEDED",2L);current.setPureCashOnly(false);
        when(ledger.get("9301")).thenReturn(current);
        when(orderRefundFeignClient.getMarketingRefundResult("9301",7001L)).thenReturn(ServerResponseEntity.success(
                new com.mall4j.cloud.api.order.vo.MarketingRefundResultVO("COMPLETED",20L,2L,List.of("5001"))));
        var result=service.getMerchant(merchant,"9301");assertEquals(20L,result.refundedPoints());
        assertEquals(2L,result.reversedRewardPoints());assertEquals(List.of("5001"),result.returnedCouponIds());
        assertEquals("COMPLETED",result.marketingCompensationStatus());
    }

    @Test
    void mixedRefundRequiresExplicitOrderOwnedCompensationCapability() {
        var legacy=new AftersaleRefundAuthorizationVO("auth-1","aftersale:9201","APPROVED","9201",1L,7001L,77L,9001L,
                "group-1","attempt-1",500L,List.of(new AftersaleRefundAuthorizationVO.Line(9002L,1,125L)),0L,125L,"CNY",true,false,Instant.now());
        assertThrows(CheckoutPaymentException.class,()->ReflectionTestUtils.invokeMethod(service,"validateAuthorization",legacy,"aftersale:9201","auth-1",9201L));
        var supported=new AftersaleRefundAuthorizationVO(legacy.authorizationId(),legacy.businessKey(),legacy.status(),legacy.aftersaleId(),legacy.approvalVersion(),legacy.userId(),legacy.shopId(),legacy.orderId(),legacy.paymentGroupId(),legacy.paymentAttemptId(),legacy.orderPayableFee(),legacy.items(),legacy.refundFreightFee(),legacy.amountFee(),legacy.currency(),true,false,legacy.authorizedAt(),true);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(()->ReflectionTestUtils.invokeMethod(service,"validateAuthorization",supported,"aftersale:9201","auth-1",9201L));
    }

    private AftersaleRefund refund(String status, long version) {
        AftersaleRefund refund = new AftersaleRefund();
        refund.setRefundId("9301"); refund.setAftersaleId("9201"); refund.setOrderId(9001L);
        refund.setBusinessKey("aftersale:9201"); refund.setAuthorizationId("auth-1");
        refund.setAttemptId("attempt-1"); refund.setPaymentGroupId("group-1");
        refund.setUserId(7001L); refund.setShopId(77L); refund.setAmountFee(125L);
        refund.setCurrency("CNY"); refund.setChannel("ALIPAY"); refund.setMode("TEST"); refund.setStatus(status);
        refund.setVersion(version); refund.setPureCashOnly(true);
        return refund;
    }

    private String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
