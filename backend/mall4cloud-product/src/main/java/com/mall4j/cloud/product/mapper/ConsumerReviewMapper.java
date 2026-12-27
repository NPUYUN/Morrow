package com.mall4j.cloud.product.mapper;

import com.mall4j.cloud.product.model.ConsumerReview;
import com.mall4j.cloud.product.model.ConsumerReviewImage;
import com.mall4j.cloud.product.model.ConsumerReviewOperation;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

public interface ConsumerReviewMapper {
    @org.apache.ibatis.annotations.Select({"<script>SELECT review_id AS reviewId,COUNT(*) AS likeCount,MAX(CASE WHEN user_id=#{userId,jdbcType=BIGINT} THEN 1 ELSE 0 END) AS liked FROM consumer_review_like WHERE review_id IN <foreach collection='ids' item='id' open='(' close=')' separator=','>#{id}</foreach> GROUP BY review_id</script>"})
    List<Map<String,Object>> likeFacts(@Param("ids") List<Long> ids,@Param("userId") Long userId);
    @org.apache.ibatis.annotations.Select("SELECT COUNT(*)>0 FROM consumer_review_moderation_history WHERE review_id=#{id} AND to_status='APPROVED'")
    boolean hasEverApproved(@Param("id") Long id);
    @org.apache.ibatis.annotations.Update("UPDATE consumer_review SET content=#{content},status='PENDING',rejection_reason=NULL,reviewed_by=NULL,reviewed_at=NULL,version=version+1 WHERE review_id=#{id} AND user_id=#{user} AND version=#{version} AND version<2147483647 AND deleted_at IS NULL AND status IN ('PENDING','REJECTED')")
    int editMain(@Param("id") Long id,@Param("user") Long user,@Param("version") int version,@Param("content") String content);
    @org.apache.ibatis.annotations.Delete("DELETE FROM consumer_review_image WHERE review_id=#{id} AND stage='MAIN'")
    int deleteMainImages(@Param("id") Long id);
    int insertMain(@Param("review") ConsumerReview review);
    int softDelete(@Param("reviewId") Long reviewId, @Param("userId") Long userId,
                   @Param("expectedVersion") Integer expectedVersion,
                   @Param("deletedAt") java.time.LocalDateTime deletedAt);
    ConsumerReview getByIdForUpdate(@Param("reviewId") Long reviewId);
    ConsumerReview getById(@Param("reviewId") Long reviewId);
    ConsumerReview getByOrderItem(@Param("orderItemId") Long orderItemId, @Param("userId") Long userId);
    List<ConsumerReview> listMine(@Param("userId") Long userId, @Param("status") String status,
                                 @Param("limit") int limit, @Param("offset") long offset);
    long countMine(@Param("userId") Long userId, @Param("status") String status);
    List<ConsumerReview> listPublic(@Param("spuId") Long spuId, @Param("sort") String sort,
                                   @Param("hasImages") Boolean hasImages,
                                   @Param("ratingGroup") String ratingGroup,
                                   @Param("limit") int limit, @Param("offset") long offset);
    long countPublic(@Param("spuId") Long spuId, @Param("hasImages") Boolean hasImages,
                     @Param("ratingGroup") String ratingGroup);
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
    @org.apache.ibatis.annotations.Update("UPDATE consumer_review SET reward_granted=1,reward_status='GRANTED' WHERE review_id=#{reviewId} AND reward_granted=0")
    int markRewardGranted(@Param("reviewId") Long reviewId);
    @org.apache.ibatis.annotations.Select("SELECT review_id AS reviewId,user_id AS userId,order_item_id AS orderItemId FROM consumer_review WHERE status='APPROVED' AND reward_eligible=1 AND reward_granted=0 AND reward_status='ELIGIBLE_PENDING' ORDER BY review_id LIMIT 100")
    List<ConsumerReview> listPendingRewards();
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
