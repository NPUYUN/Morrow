package com.mall4j.cloud.order.mapper;

import com.mall4j.cloud.order.model.MarketingPaymentFacts;
import org.apache.ibatis.annotations.Param;
import java.util.List;

/** Independent mapper for marketing settlement facts; CheckoutMapper remains untouched. */
public interface MarketingSettlementMapper {
    MarketingPaymentFacts getPaidGroupForOrders(@Param("orderIds") List<Long> orderIds,
                                                @Param("orderCount") int orderCount);
    Long sumPaidGoodsFee(@Param("orderIds") List<Long> orderIds);
}
