package com.mall4j.cloud.order.mapper;

import com.mall4j.cloud.order.model.AftersaleEntity;
import com.mall4j.cloud.order.model.AftersaleEventEntity;
import com.mall4j.cloud.order.model.AftersaleFileEntity;
import com.mall4j.cloud.order.model.AftersaleItemEntity;
import com.mall4j.cloud.order.model.AftersaleReturnEntity;
import com.mall4j.cloud.order.model.AftersaleRefundAuthorization;
import com.mall4j.cloud.order.model.AftersaleRefundOutbox;
import com.mall4j.cloud.order.model.AftersaleRefundResultEvent;
import com.mall4j.cloud.order.model.AftersaleRestockOutbox;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface AftersaleMapper {
    @org.apache.ibatis.annotations.Select("SELECT COUNT(*)>0 FROM order_aftersale_platform_arbitration WHERE aftersale_id=#{aftersaleId}")
    boolean hasPlatformDecision(@Param("aftersaleId") Long aftersaleId);
    @org.apache.ibatis.annotations.Update("UPDATE order_item_refund_ledger SET status='RESERVED',update_time=UTC_TIMESTAMP(3) WHERE aftersale_id=#{aftersaleId} AND user_id=#{userId} AND status='RELEASED'")
    int restoreReleasedReservations(@Param("aftersaleId") Long aftersaleId,@Param("userId") Long userId);
    int insertApplication(@Param("application") AftersaleEntity application);
    int insertItems(@Param("items") List<AftersaleItemEntity> items);
    int insertFiles(@Param("files") List<AftersaleFileEntity> files);
    int insertReservations(@Param("items") List<AftersaleItemEntity> items);
    int insertEvent(@Param("event") AftersaleEventEntity event);
    AftersaleEntity getOwned(@Param("aftersaleId") Long aftersaleId, @Param("userId") Long userId);
    AftersaleEntity lockOwned(@Param("aftersaleId") Long aftersaleId, @Param("userId") Long userId);
    List<AftersaleItemEntity> listItems(@Param("aftersaleIds") List<Long> aftersaleIds,
                                       @Param("userId") Long userId);
    List<AftersaleFileEntity> listFiles(@Param("aftersaleIds") List<Long> aftersaleIds,
                                       @Param("userId") Long userId);
    List<AftersaleEventEntity> listEvents(@Param("aftersaleIds") List<Long> aftersaleIds);
    long countOwned(@Param("userId") Long userId, @Param("status") String status);
    List<AftersaleEntity> pageOwned(@Param("userId") Long userId, @Param("status") String status,
                                    @Param("offset") long offset, @Param("pageSize") int pageSize);
    boolean hasUnresolvedRefund(@Param("aftersaleId") Long aftersaleId);
    int countReserved(@Param("aftersaleId") Long aftersaleId, @Param("userId") Long userId);
    int closePending(@Param("aftersaleId") Long aftersaleId, @Param("userId") Long userId,
                     @Param("version") Integer version);
    int releaseReservations(@Param("aftersaleId") Long aftersaleId, @Param("userId") Long userId);

    long countMerchant(@Param("shopId") Long shopId, @Param("keyword") String keyword, @Param("status") String status);
    List<AftersaleEntity> pageMerchant(@Param("shopId") Long shopId, @Param("status") String status,
                                       @Param("keyword") String keyword, @Param("offset") long offset,
                                       @Param("pageSize") int pageSize);
    AftersaleEntity getMerchant(@Param("aftersaleId") Long aftersaleId, @Param("shopId") Long shopId);
    AftersaleEntity lockMerchant(@Param("aftersaleId") Long aftersaleId, @Param("shopId") Long shopId);
    List<AftersaleItemEntity> listMerchantItems(@Param("aftersaleIds") List<Long> aftersaleIds,
                                                @Param("shopId") Long shopId);
    AftersaleReturnEntity getReturnInfo(@Param("aftersaleId") Long aftersaleId);
    int insertReturnSnapshot(@Param("aftersaleId") Long aftersaleId, @Param("addressJson") String addressJson);
    int submitReturn(@Param("aftersaleId") Long aftersaleId, @Param("shopId") Long shopId,
                     @Param("version") Integer version, @Param("carrierCode") String carrierCode,
                     @Param("trackingNumber") String trackingNumber, @Param("mode") String mode);
    int inspectReturn(@Param("aftersaleId") Long aftersaleId, @Param("shopId") Long shopId,
                      @Param("version") Integer version, @Param("received") boolean received,
                      @Param("resellable") boolean resellable, @Param("inspectionJson") String inspectionJson);
    int changeStatus(@Param("aftersaleId") Long aftersaleId, @Param("shopId") Long shopId,
                     @Param("version") Integer version, @Param("expectedStatus") String expectedStatus,
                     @Param("status") String status, @Param("rejectionReason") String rejectionReason,
                     @Param("refundId") String refundId, @Param("authorizationId") String authorizationId);
    int insertFulfillmentGuard(@Param("orderId") Long orderId);
    Long lockFulfillmentGuard(@Param("orderId") Long orderId);
    Long findFulfillmentGuard(@Param("orderId") Long orderId);
    boolean hasBlockingAftersale(@Param("orderId") Long orderId);
    boolean hasBlockingAftersaleSnapshot(@Param("orderId") Long orderId);
    List<Long> overdueMerchantReviews(@Param("limit") int limit, @Param("now") java.util.Date now);
    int moveOverdueToPlatform(@Param("aftersaleId") Long aftersaleId, @Param("now") java.util.Date now);
    int insertRefundAuthorization(@Param("authorization") AftersaleRefundAuthorization authorization);
    AftersaleRefundAuthorization getRefundAuthorization(@Param("businessKey") String businessKey,
                                                         @Param("authorizationId") String authorizationId);
    int insertRefundOutbox(@Param("outbox") AftersaleRefundOutbox outbox);
    List<AftersaleRefundOutbox> lockRefundOutbox(@Param("limit") int limit);
    Long maxGlobalPendingRefundOutboxId();
    List<AftersaleRefundOutbox> listGlobalPendingRefundOutbox(@Param("limit") int limit,@Param("afterId") long afterId,@Param("upperId") long upperId);
    int claimRefundOutbox(@Param("item") AftersaleRefundOutbox item);
    int finishRefundClaim(@Param("item") AftersaleRefundOutbox item,@Param("status") String status,@Param("errorCode") String errorCode);
    int activateGlobalRefundOutbox(@Param("authorizationId") String authorizationId, @Param("globalXid") String globalXid);
    int cancelGlobalRefundOutbox(@Param("authorizationId") String authorizationId, @Param("globalXid") String globalXid);
    int updateRefundOutbox(@Param("authorizationId") String authorizationId, @Param("status") String status,
                           @Param("errorCode") String errorCode);
    int insertRefundResultEvent(@Param("event") AftersaleRefundResultEvent event);
    AftersaleRefundResultEvent getRefundResultEvent(@Param("eventId") String eventId);
    AftersaleRefundResultEvent getLatestRefundResultEvent(@Param("authorizationId") String authorizationId);
    int updateRefundOutcome(@Param("aftersaleId") Long aftersaleId, @Param("authorizationId") String authorizationId,
                            @Param("status") String status, @Param("refundId") String refundId);
    int setRefundLedgerOutcome(@Param("aftersaleId") Long aftersaleId, @Param("status") String status);
    int countHeldRefundLedger(@Param("aftersaleId") Long aftersaleId);
    int insertRestockOutbox(@Param("items") List<AftersaleRestockOutbox> items);
    boolean isFullUnshippedRefund(@Param("aftersaleId") Long aftersaleId);
    int closeFullyReturnedPaidOrder(@Param("orderId") Long orderId,@Param("userId") Long userId,
                                    @Param("shopId") Long shopId,@Param("version") Long version);
    List<AftersaleRestockOutbox> lockRestockOutbox(@Param("limit") int limit);
    AftersaleRestockOutbox getApprovedRestock(@Param("businessId") String businessId);
    int updateRestockOutbox(@Param("businessId") String businessId, @Param("status") String status);
}
