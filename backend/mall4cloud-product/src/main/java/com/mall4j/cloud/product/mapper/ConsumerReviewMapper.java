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
