package com.mall4j.cloud.payment.mapper;

import com.mall4j.cloud.payment.model.CheckoutPaymentAttempt;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface CheckoutPaymentAttemptMapper {
    int insertIgnore(@Param("attempt") CheckoutPaymentAttempt attempt);
    CheckoutPaymentAttempt getById(@Param("attemptId") String attemptId, @Param("userId") Long userId);
    CheckoutPaymentAttempt getByKey(@Param("userId") Long userId, @Param("idempotencyKey") String idempotencyKey);
    List<CheckoutPaymentAttempt> listOpenByGroup(@Param("paymentGroupId") String paymentGroupId);
    int updateStatus(@Param("attemptId") String attemptId, @Param("expectedStatus") String expectedStatus,
                     @Param("status") String status, @Param("providerTradeNo") String providerTradeNo,
                     @Param("paidFee") Long paidFee, @Param("paidAtEpochMs") Long paidAtEpochMs,
                     @Param("failureReason") String failureReason);
    int countOpenByGroup(@Param("paymentGroupId") String paymentGroupId);
}
