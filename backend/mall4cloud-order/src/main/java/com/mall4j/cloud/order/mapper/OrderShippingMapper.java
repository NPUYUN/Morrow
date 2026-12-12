package com.mall4j.cloud.order.mapper;

import com.mall4j.cloud.order.model.LogisticsCarrier;
import com.mall4j.cloud.order.model.OrderShipment;
import org.apache.ibatis.annotations.Param;
import java.util.List;

public interface OrderShippingMapper {
    List<LogisticsCarrier> listEnabledCarriers();
    LogisticsCarrier getCarrier(@Param("carrierCode") String carrierCode);
    int insertIdempotency(@Param("shopId") Long shopId, @Param("actorUserId") Long actorUserId,
                          @Param("key") String key, @Param("requestHash") String requestHash);
    ShippingIdempotency lockIdempotency(@Param("shopId") Long shopId, @Param("actorUserId") Long actorUserId,
                                        @Param("key") String key);
    int completeIdempotency(@Param("shopId") Long shopId, @Param("actorUserId") Long actorUserId,
                            @Param("key") String key, @Param("resultJson") String resultJson);
    int insertShipment(@Param("shipment") OrderShipment shipment);
    OrderShipment getShipment(@Param("orderId") Long orderId, @Param("shopId") Long shopId);
    List<Long> listShipmentOrderIds(@Param("orderIds") List<Long> orderIds, @Param("shopId") Long shopId);
}
