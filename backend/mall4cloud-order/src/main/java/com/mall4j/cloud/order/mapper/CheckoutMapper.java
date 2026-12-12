package com.mall4j.cloud.order.mapper;

import com.mall4j.cloud.api.order.vo.CheckoutPaymentGroupVO;
import com.mall4j.cloud.order.model.CheckoutQuoteEntity;
import com.mall4j.cloud.order.model.CheckoutPaymentGroupOrder;
import com.mall4j.cloud.order.model.CheckoutSubmissionEntity;
import com.mall4j.cloud.order.model.CheckoutTrade;
import com.mall4j.cloud.order.model.CheckoutOrderOperation;
import com.mall4j.cloud.order.model.OrderSettlementSnapshot;
import com.mall4j.cloud.order.model.OrderItemSettlementSnapshot;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface CheckoutMapper {
    int insertOrderOperationIgnore(@Param("operation") CheckoutOrderOperation operation);
    int insertOrderOperation(@Param("operation") CheckoutOrderOperation operation);
    CheckoutOrderOperation getOrderOperation(@Param("userId") Long userId, @Param("operationPath") String operationPath,
                                              @Param("idempotencyKey") String idempotencyKey);
    CheckoutOrderOperation lockOrderOperation(@Param("userId") Long userId, @Param("operationPath") String operationPath,
                                               @Param("idempotencyKey") String idempotencyKey);
    int completeOrderOperation(@Param("userId") Long userId, @Param("operationPath") String operationPath,
                               @Param("idempotencyKey") String idempotencyKey, @Param("resultJson") String resultJson);
    int insertQuote(@Param("quote") CheckoutQuoteEntity quote);
    CheckoutQuoteEntity lockQuote(@Param("quoteId") String quoteId,@Param("userId") Long userId);
    CheckoutQuoteEntity getQuote(@Param("quoteId") String quoteId, @Param("userId") Long userId);
    int markQuoteSubmitted(@Param("quoteId") String quoteId, @Param("userId") Long userId);

    int insertSubmissionIgnore(@Param("submission") CheckoutSubmissionEntity submission);
    CheckoutSubmissionEntity getSubmission(@Param("userId") Long userId,
                                            @Param("idempotencyKey") String idempotencyKey);
    CheckoutSubmissionEntity getSubmissionByQuote(@Param("userId") Long userId,
                                                   @Param("quoteId") String quoteId);
    int completeSubmission(@Param("userId") Long userId, @Param("idempotencyKey") String idempotencyKey,
                           @Param("resultJson") String resultJson);
    int failSubmission(@Param("userId") Long userId, @Param("idempotencyKey") String idempotencyKey,
                       @Param("errorJson") String errorJson);

    int insertPaymentGroup(@Param("group") CheckoutPaymentGroupVO group);
    int insertTrade(@Param("trade") CheckoutTrade trade);
    int setTradeActiveGroup(@Param("tradeId") Long tradeId, @Param("paymentGroupId") String paymentGroupId,
                            @Param("status") String status);
    int insertPaymentGroupOrders(@Param("paymentGroupId") String paymentGroupId,
                                 @Param("allocations") List<CheckoutPaymentGroupOrder> allocations);
    CheckoutPaymentGroupVO getPaymentGroup(@Param("paymentGroupId") String paymentGroupId);
    CheckoutPaymentGroupVO lockPaymentGroup(@Param("paymentGroupId") String paymentGroupId);
    CheckoutPaymentGroupVO getPaymentGroupByOrder(@Param("orderId") Long orderId,
                                                   @Param("userId") Long userId);
    CheckoutPaymentGroupVO getLatestPaymentGroupByOrder(@Param("orderId") Long orderId,
                                                         @Param("userId") Long userId);
    List<Long> getPaymentGroupOrderIds(@Param("paymentGroupId") String paymentGroupId);
    List<Long> lockPaymentGroupOrderIds(@Param("paymentGroupId") String paymentGroupId);
    int deactivatePaymentGroupOrders(@Param("paymentGroupId") String paymentGroupId,
                                     @Param("orderIds") List<Long> orderIds);
    int deactivatePaymentGroupOrder(@Param("paymentGroupId") String paymentGroupId,
                                    @Param("orderId") Long orderId);
    int transitionPaymentGroup(@Param("paymentGroupId") String paymentGroupId,
                               @Param("userId") Long userId,
                               @Param("expectedStatus") String expectedStatus,
                               @Param("nextStatus") String nextStatus,
                               @Param("paymentAttemptId") String paymentAttemptId);

    int insertOrderSettlementSnapshot(@Param("snapshot") OrderSettlementSnapshot snapshot);
    int insertReplacementSettlementSnapshot(@Param("snapshot") OrderSettlementSnapshot snapshot);
    int updateUnpaidOrderTotal(@Param("orderId") Long orderId, @Param("userId") Long userId, @Param("oldTotal") long oldTotal, @Param("newTotal") long newTotal);
    int insertReplacementItemSettlementSnapshots(@Param("items") List<OrderItemSettlementSnapshot> items);
    int insertOrderItemSettlementSnapshots(@Param("items") List<OrderItemSettlementSnapshot> items);
    OrderSettlementSnapshot getOrderSettlementSnapshot(@Param("orderId") Long orderId,
                                                       @Param("userId") Long userId);
    List<OrderItemSettlementSnapshot> getOrderItemSettlementSnapshots(@Param("orderId") Long orderId,
                                                                       @Param("userId") Long userId);
    List<OrderItemSettlementSnapshot> getOrderItemSettlementSnapshotsByOrderIds(@Param("orderIds") List<Long> orderIds,
                                                                                 @Param("userId") Long userId);
    List<OrderItemRefundTotal> getOrderItemRefundTotals(@Param("orderItemIds") List<Long> orderItemIds,
                                                        @Param("userId") Long userId);
}
