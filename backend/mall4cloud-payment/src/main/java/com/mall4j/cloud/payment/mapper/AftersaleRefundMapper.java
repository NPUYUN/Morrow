package com.mall4j.cloud.payment.mapper;

import com.mall4j.cloud.payment.model.AftersaleRefund;
import com.mall4j.cloud.payment.model.AftersaleRefundOutbox;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface AftersaleRefundMapper {
    AftersaleRefund getByBusinessKey(@Param("businessKey") String businessKey);
    AftersaleRefund getByRefundId(@Param("refundId") String refundId);
    AftersaleRefund lockByRefundId(@Param("refundId") String refundId);
    List<AftersaleRefund> listUnresolvedRefunds(@Param("limit") int limit);
    int insert(@Param("refund") AftersaleRefund refund);
    long sumReservedByAttempt(@Param("attemptId") String attemptId);
    long sumReservedByOrder(@Param("attemptId") String attemptId, @Param("orderId") Long orderId);
    int updateStatus(@Param("refundId") String refundId, @Param("expectedVersion") Long expectedVersion,
                     @Param("status") String status, @Param("providerRefundId") String providerRefundId,
                     @Param("failureReason") String failureReason);
    int recordSameStatusEvidence(@Param("refundId") String refundId, @Param("version") Long version,
                                 @Param("status") String status, @Param("providerRefundId") String providerRefundId,
                                 @Param("failureReason") String failureReason);
    int insertOutbox(@Param("event") AftersaleRefundOutbox event);
    List<AftersaleRefundOutbox> listPendingOutbox(@Param("limit") int limit);
    int markOutboxDelivered(@Param("eventId") String eventId);
    int deferOutbox(@Param("eventId") String eventId);
}
