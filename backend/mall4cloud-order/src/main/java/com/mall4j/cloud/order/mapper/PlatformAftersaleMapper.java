package com.mall4j.cloud.order.mapper;

import com.mall4j.cloud.order.model.AftersaleEntity;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface PlatformAftersaleMapper {
    AftersaleEntity getAccessible(@Param("aftersaleId") long aftersaleId);
    AftersaleEntity lockAccessible(@Param("aftersaleId") long aftersaleId);
    long count(@Param("status") String status,@Param("shopId") Long shopId,@Param("keyword") String keyword);
    List<AftersaleEntity> page(@Param("status") String status,@Param("shopId") Long shopId,
            @Param("keyword") String keyword,@Param("offset") long offset,@Param("pageSize") int pageSize);
    int insertDecision(@Param("aftersaleId") long aftersaleId,@Param("actorId") long actorId,
            @Param("approvalVersion") int approvalVersion,@Param("decision") String decision,
            @Param("reason") String reason,@Param("refundGoodsFee") long refundGoodsFee,
            @Param("refundFreightFee") long refundFreightFee,@Param("idempotencyKey") String idempotencyKey,
            @Param("requestDigest") String requestDigest);
}
