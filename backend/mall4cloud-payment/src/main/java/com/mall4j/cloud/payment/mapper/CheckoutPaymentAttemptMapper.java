package com.mall4j.cloud.payment.mapper;

import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import com.mall4j.cloud.payment.model.CheckoutPaymentFence;
import com.mall4j.cloud.payment.model.CheckoutRefundIntent;
import com.mall4j.cloud.payment.model.CheckoutPaymentEvent;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface CheckoutPaymentAttemptMapper {
    int countUnresolvedOrPaidByGroup(@Param("paymentGroupId") String paymentGroupId);

    boolean hasUnresolvedRefundIntent(@Param("paymentGroupId") String paymentGroupId,@Param("userId") Long userId);
    int insertFenceIgnore(@Param("fence") CheckoutPaymentFence fence);
    CheckoutPaymentFence lockFence(@Param("paymentGroupId") String paymentGroupId);
    CheckoutPaymentFence getFence(@Param("paymentGroupId") String paymentGroupId);
    int transitionFence(@Param("paymentGroupId") String paymentGroupId, @Param("userId") Long userId,
                        @Param("expectedState") String expectedState, @Param("nextState") String nextState);
    int insertIgnore(@Param("attempt") CheckoutPaymentAttempt attempt);
    CheckoutPaymentAttempt getById(@Param("attemptId") String attemptId, @Param("userId") Long userId);
    CheckoutPaymentAttempt getByKey(@Param("userId") Long userId, @Param("operationPath") String operationPath,
                                    @Param("idempotencyKey") String idempotencyKey);
    int insertOperationIgnore(@Param("userId") Long userId, @Param("operationPath") String operationPath,
                              @Param("idempotencyKey") String idempotencyKey, @Param("requestDigest") String requestDigest);
    String getOperationDigest(@Param("userId") Long userId, @Param("operationPath") String operationPath,
                              @Param("idempotencyKey") String idempotencyKey);
    String getOperationResult(@Param("userId") Long userId, @Param("operationPath") String operationPath,
                              @Param("idempotencyKey") String idempotencyKey);
    int completeOperation(@Param("userId") Long userId, @Param("operationPath") String operationPath,
                          @Param("idempotencyKey") String idempotencyKey, @Param("resultJson") String resultJson);
    int insertRefundIgnore(@Param("refund") CheckoutRefundIntent refund);
    CheckoutRefundIntent getRefundByAttempt(@Param("attemptId") String attemptId);
    CheckoutRefundIntent getRefundById(@Param("refundId") String refundId);
    int updateRefundResult(@Param("refundId") String refundId, @Param("status") String status,
                           @Param("providerRefundId") String providerRefundId, @Param("failureReason") String failureReason);
    int insertNonceIgnore(@Param("nonce") String nonce, @Param("expiresAtEpochMs") Long expiresAtEpochMs);
    int insertEventIgnore(@Param("event") CheckoutPaymentEvent event);
    CheckoutPaymentEvent getEventById(@Param("eventId") String eventId);
    CheckoutPaymentEvent getEventByBusinessKey(@Param("eventType") String eventType, @Param("businessKey") String businessKey);
    CheckoutPaymentEvent getEventByKey(@Param("eventType") String eventType, @Param("operationPath") String operationPath,
                                       @Param("idempotencyKey") String idempotencyKey);
    int completeEvent(@Param("eventId") String eventId, @Param("resultJson") String resultJson);
    CheckoutPaymentAttempt getByIdInternal(@Param("attemptId") String attemptId);
    CheckoutPaymentAttempt lockByIdInternal(@Param("attemptId") String attemptId);
    int recordRefundEvent(@Param("refundId") String refundId, @Param("status") String status,
                          @Param("providerRefundId") String providerRefundId);
    int purgeExpiredNonces(@Param("nowEpochMs") Long nowEpochMs);
    List<CheckoutPaymentAttempt> listOpenByGroup(@Param("paymentGroupId") String paymentGroupId);
    CheckoutPaymentAttempt getLatestByGroup(@Param("paymentGroupId") String paymentGroupId);
    int updateStatus(@Param("attemptId") String attemptId, @Param("expectedStatus") String expectedStatus,
                     @Param("status") String status, @Param("providerTradeNo") String providerTradeNo,
                     @Param("paidFee") Long paidFee, @Param("paidAtEpochMs") Long paidAtEpochMs,
                     @Param("failureReason") String failureReason);
    int countOpenByGroup(@Param("paymentGroupId") String paymentGroupId);
}
