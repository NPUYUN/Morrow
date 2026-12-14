package com.mall4j.cloud.order.mapper;

import com.mall4j.cloud.order.model.OrderItemMarketingAllocation;
import org.apache.ibatis.annotations.Param;
import java.util.List;

/** Owns immutable marketing split rows independently from the shared checkout mapper. */
public interface OrderItemMarketingAllocationMapper {
    int insertReplacementBatch(@Param("rows") List<OrderItemMarketingAllocation> rows);
    int insertBatch(@Param("rows") List<OrderItemMarketingAllocation> rows);
}
