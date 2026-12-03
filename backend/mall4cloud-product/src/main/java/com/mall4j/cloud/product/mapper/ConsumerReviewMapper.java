package com.mall4j.cloud.product.mapper;

import com.mall4j.cloud.product.model.ConsumerReview;
import com.mall4j.cloud.product.model.ConsumerReviewImage;
import com.mall4j.cloud.product.model.ConsumerReviewOperation;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

public interface ConsumerReviewMapper {
    int insertMain(@Param("review") ConsumerReview review);
    ConsumerReview getByIdForUpdate(@Param("reviewId") Long reviewId);
    ConsumerReview getById(@Param("reviewId") Long reviewId);
    ConsumerReview getByOrderItem(@Param("orderItemId") Long orderItemId, @Param("userId") Long userId);
    List<ConsumerReview> listMine(@Param("userId") Long userId, @Param("status") String status,
                                 @Param("limit") int limit, @Param("offset") long offset);
    long countMine(@Param("userId") Long userId, @Param("status") String status);
    List<ConsumerReview> listPublic(@Param("spuId") Long spuId, @Param("sort") String sort,
                                   @Param("hasImages") Boolean hasImages,
                                   @Param("limit") int limit, @Param("offset") long offset);
    long countPublic(@Param("spuId") Long spuId, @Param("hasImages") Boolean hasImages);
    Map<String, Object> aggregateApproved(@Param("spuId") Long spuId);
    List<ConsumerReview> listMerchant(@Param("shopId") Long shopId, @Param("keyword") String keyword,
                                      @Param("replied") Boolean replied, @Param("limit") int limit,
                                      @Param("offset") long offset);
    long countMerchant(@Param("shopId") Long shopId, @Param("keyword") String keyword,
                       @Param("replied") Boolean replied);
    ConsumerReview getMerchant(@Param("reviewId") Long reviewId, @Param("shopId") Long shopId);
    ConsumerReview getMerchantForUpdate(@Param("reviewId") Long reviewId, @Param("shopId") Long shopId);
    List<ConsumerReview> listPlatform(@Param("status") String status, @Param("keyword") String keyword,
                                      @Param("limit") int limit, @Param("offset") long offset);
    long countPlatform(@Param("status") String status, @Param("keyword") String keyword);
    int audit(@Param("reviewId") Long reviewId, @Param("expectedVersion") Integer expectedVersion,
              @Param("status") String status, @Param("rejectionReason") String rejectionReason,
              @Param("reviewedBy") Long reviewedBy, @Param("reviewedAt") java.time.LocalDateTime reviewedAt,
              @Param("rewardEligible") boolean rewardEligible, @Param("rewardGranted") boolean rewardGranted,
              @Param("rewardStatus") String rewardStatus);
    int reply(@Param("reviewId") Long reviewId, @Param("shopId") Long shopId,
              @Param("expectedVersion") Integer expectedVersion, @Param("reply") String reply,
              @Param("repliedBy") Long repliedBy, @Param("repliedAt") java.time.LocalDateTime repliedAt);
    int insertModerationHistory(@Param("reviewId") Long reviewId, @Param("actorId") Long actorId,
              @Param("actorSysType") Integer actorSysType, @Param("action") String action,
              @Param("fromStatus") String fromStatus, @Param("toStatus") String toStatus,
              @Param("reason") String reason, @Param("previousReply") String previousReply,
              @Param("replyContent") String replyContent, @Param("version") Integer version,
              @Param("rewardEligible") boolean rewardEligible, @Param("rewardGranted") boolean rewardGranted,
              @Param("createdAt") java.time.LocalDateTime createdAt);
    int insertModerationOperation(@Param("actorSysType") Integer actorSysType,
              @Param("actorId") Long actorId, @Param("operation") String operation,
              @Param("key") String key, @Param("requestHash") String requestHash);
    ConsumerReviewOperation getModerationOperationForUpdate(@Param("actorSysType") Integer actorSysType,
              @Param("actorId") Long actorId, @Param("operation") String operation, @Param("key") String key);
    int completeModerationOperation(@Param("actorSysType") Integer actorSysType, @Param("actorId") Long actorId,
              @Param("operation") String operation, @Param("key") String key,
              @Param("requestHash") String requestHash, @Param("resultJson") String resultJson);
    int insertMerchantReplyOperation(@Param("shopId") Long shopId, @Param("actorId") Long actorId,
              @Param("reviewId") Long reviewId, @Param("key") String key,
              @Param("requestHash") String requestHash);
    ConsumerReviewOperation getMerchantReplyOperationForUpdate(@Param("shopId") Long shopId,
              @Param("actorId") Long actorId, @Param("reviewId") Long reviewId, @Param("key") String key);
    int completeMerchantReplyOperation(@Param("shopId") Long shopId, @Param("actorId") Long actorId,
              @Param("reviewId") Long reviewId, @Param("key") String key,
              @Param("requestHash") String requestHash, @Param("resultJson") String resultJson);
    List<ConsumerReviewImage> listImages(@Param("reviewIds") List<Long> reviewIds,
                                         @Param("stage") String stage);
    int insertImages(@Param("images") List<ConsumerReviewImage> images);
    int insertOperation(@Param("userId") Long userId, @Param("operation") String operation,
                        @Param("key") String key, @Param("requestHash") String requestHash);
    ConsumerReviewOperation getOperationForUpdate(@Param("userId") Long userId,
                                                   @Param("operation") String operation,
                                                   @Param("key") String key);
    int completeOperation(@Param("userId") Long userId, @Param("operation") String operation,
                          @Param("key") String key, @Param("requestHash") String requestHash,
                          @Param("resultJson") String resultJson);
    int append(@Param("reviewId") Long reviewId, @Param("userId") Long userId,
               @Param("expectedVersion") Integer expectedVersion,
               @Param("content") String content, @Param("appendCreatedAt") java.time.LocalDateTime appendCreatedAt);
    List<ConsumerReview> getByOrderItems(@Param("userId") Long userId,
                                         @Param("orderItemIds") List<Long> orderItemIds);
    List<Long> findExistingOrderItemIds(@Param("orderItemIds") List<Long> orderItemIds);
}
