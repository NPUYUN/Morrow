package com.mall4j.cloud.order.mapper;

import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.model.CheckoutSubmissionEntity;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface CheckoutMapper {
    int insertQuote(@Param("quote") CheckoutQuoteEntity quote);
    CheckoutQuoteEntity getQuote(@Param("quoteId") String quoteId, @Param("userId") Long userId);
    int markQuoteSubmitted(@Param("quoteId") String quoteId, @Param("userId") Long userId);

    int insertSubmissionIgnore(@Param("submission") CheckoutSubmissionEntity submission);
    CheckoutSubmissionEntity getSubmission(@Param("userId") Long userId,
                                            @Param("idempotencyKey") String idempotencyKey);
    int completeSubmission(@Param("userId") Long userId, @Param("idempotencyKey") String idempotencyKey,
                           @Param("resultJson") String resultJson);
    int failSubmission(@Param("userId") Long userId, @Param("idempotencyKey") String idempotencyKey,
                       @Param("errorJson") String errorJson);

    int insertPaymentGroup(@Param("group") CheckoutPaymentGroupVO group);
    int insertPaymentGroupOrders(@Param("paymentGroupId") String paymentGroupId,
                                 @Param("orderIds") List<Long> orderIds);
    CheckoutPaymentGroupVO getPaymentGroup(@Param("paymentGroupId") String paymentGroupId);
    CheckoutPaymentGroupVO getPaymentGroupByOrder(@Param("orderId") Long orderId,
                                                   @Param("userId") Long userId);
    List<Long> getPaymentGroupOrderIds(@Param("paymentGroupId") String paymentGroupId);
    int deactivatePaymentGroupOrders(@Param("paymentGroupId") String paymentGroupId,
                                     @Param("orderIds") List<Long> orderIds);
    int deactivatePaymentGroupOrder(@Param("paymentGroupId") String paymentGroupId,
                                    @Param("orderId") Long orderId);
    int transitionPaymentGroup(@Param("paymentGroupId") String paymentGroupId,
                               @Param("userId") Long userId,
                               @Param("expectedStatus") String expectedStatus,
                               @Param("nextStatus") String nextStatus,
                               @Param("paymentAttemptId") String paymentAttemptId);
}
