package com.mall4j.cloud.product.mapper;

import org.apache.ibatis.annotations.Param;

public interface StockLedgerMapper {
    int insertEvent(@Param("skuId") Long skuId,
                    @Param("businessId") String businessId,
                    @Param("kind") String kind,
                    @Param("actualDelta") Integer actualDelta,
                    @Param("reservedDelta") Integer reservedDelta,
                    @Param("actualAfter") Integer actualAfter,
                    @Param("reservedAfter") Integer reservedAfter,
                    @Param("reason") String reason);
}
