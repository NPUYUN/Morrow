package com.mall4j.cloud.product.mapper;

import com.mall4j.cloud.product.bo.SkuWithStockBO;
import com.mall4j.cloud.product.model.SkuStockLock;
import com.mall4j.cloud.product.model.SkuStockLockBatch;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** Database operations for protected order-driven stock reservations. */
public interface SkuStockLockMapper {
    int insertBatchClaim(@Param("orderId") Long orderId, @Param("payloadHash") String payloadHash);
    int insertBatchClaimForReservation(@Param("orderId") Long orderId, @Param("payloadHash") String payloadHash);
    Integer acquireReservationOrderLock(@Param("orderId") Long orderId, @Param("timeoutSeconds") int timeoutSeconds);
    Integer releaseReservationOrderLock(@Param("orderId") Long orderId);
    SkuStockLockBatch getBatchForUpdate(@Param("orderId") Long orderId);
    int setBatchPayloadIfMissing(@Param("orderId") Long orderId, @Param("payloadHash") String payloadHash,
                                 @Param("status") Integer status);
    int updateBatchStatus(@Param("orderId") Long orderId, @Param("expected") Integer expected,
                          @Param("status") Integer status);
    void saveBatch(@Param("skuStockLocks") List<SkuStockLock> skuStockLocks);
    List<SkuStockLock> listByOrderIdsForUpdate(@Param("orderIds") List<Long> orderIds);
    int updateStatusById(@Param("id") Long id, @Param("expected") Integer expected,
                         @Param("status") Integer status);
    List<SkuWithStockBO> listByOrderIds(@Param("orderIds") List<Long> orderIds);

    int countActiveBySkuIds(@Param("skuIds") List<Long> skuIds);
    int countPendingByOrderIds(@Param("orderIds") List<Long> orderIds);
}
