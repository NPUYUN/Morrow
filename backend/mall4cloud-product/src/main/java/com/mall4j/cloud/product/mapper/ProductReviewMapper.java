package com.mall4j.cloud.product.mapper;

import com.mall4j.cloud.api.product.vo.SpuVO;
import com.mall4j.cloud.product.model.SpuReviewOperation;
import com.mall4j.cloud.product.model.SpuReviewState;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface ProductReviewMapper {
    SpuReviewState getStateForUpdate(@Param("spuId") Long spuId);
    int markDeleted(@Param("spuId") Long spuId, @Param("shopId") Long shopId,
                    @Param("expectedVersion") Integer expectedVersion);
    int updateReviewState(@Param("spuId") Long spuId, @Param("expectedVersion") Integer expectedVersion,
                          @Param("reviewStatus") String reviewStatus, @Param("saleStatus") Integer saleStatus,
                          @Param("reviewReason") String reviewReason);
    List<SpuVO> listReviewQueue(@Param("reviewStatus") String reviewStatus, @Param("shopId") Long shopId,
                                @Param("keyword") String keyword, @Param("limit") int limit,
                                @Param("offset") long offset);
    long countReviewQueue(@Param("reviewStatus") String reviewStatus, @Param("shopId") Long shopId,
                         @Param("keyword") String keyword);
    int insertOperation(@Param("sysType") Integer sysType, @Param("userId") Long userId,
                        @Param("operation") String operation, @Param("spuId") Long spuId,
                        @Param("idempotencyKey") String idempotencyKey, @Param("requestHash") String requestHash);
    SpuReviewOperation getOperationForUpdate(@Param("sysType") Integer sysType, @Param("userId") Long userId,
                                             @Param("operation") String operation, @Param("spuId") Long spuId,
                                             @Param("idempotencyKey") String idempotencyKey);
    int completeOperation(@Param("sysType") Integer sysType, @Param("userId") Long userId,
                          @Param("operation") String operation, @Param("spuId") Long spuId,
                          @Param("idempotencyKey") String idempotencyKey, @Param("requestHash") String requestHash,
                          @Param("resultJson") String resultJson);
    int insertHistory(@Param("spuId") Long spuId, @Param("shopId") Long shopId,
                      @Param("actorId") Long actorId, @Param("actorSysType") Integer actorSysType,
                      @Param("action") String action, @Param("fromStatus") String fromStatus,
                      @Param("toStatus") String toStatus, @Param("reason") String reason,
                      @Param("version") Integer version, @Param("idempotencyKey") String idempotencyKey);
}
