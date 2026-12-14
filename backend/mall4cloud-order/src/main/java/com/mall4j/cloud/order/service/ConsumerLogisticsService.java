package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import com.mall4j.cloud.order.model.Order;
import com.mall4j.cloud.order.model.OrderShipment;
import com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

@Service
public class ConsumerLogisticsService {
    private static final Set<String> MODES = Set.of("TEST", "LIVE");
    private final ConsumerOrderQueryService orderQueryService;
    private final OrderShippingMapper shippingMapper;

    public ConsumerLogisticsService(ConsumerOrderQueryService orderQueryService, OrderShippingMapper shippingMapper) {
        this.orderQueryService = orderQueryService;
        this.shippingMapper = shippingMapper;
    }

    @Transactional(readOnly = true)
    public ConsumerLogisticsVO logistics(UserInfoInTokenBO identity, String rawOrderId) {
        Order order = orderQueryService.getOwnedOrder(identity, rawOrderId);
        ConsumerLogisticsVO result = new ConsumerLogisticsVO();
        result.setEvents(List.of());
        OrderShipment shipment = shippingMapper.getShipment(order.getOrderId(), order.getShopId());
        if (shipment == null) {
            result.setStatus("UNAVAILABLE");
            result.setUpdatedAt(null);
            result.setUnavailableReason("该订单尚无已保存的发货记录");
            return result;
        }
        if (shipment.getMode() == null || !MODES.contains(shipment.getMode()) || shipment.getCarrierCode() == null || shipment.getCarrierName() == null
                || shipment.getTrackingNumber() == null || shipment.getCreatedAt() == null) {
            result.setStatus("UNAVAILABLE");
            result.setUpdatedAt(null);
            result.setUnavailableReason("本订单的发货记录缺少有效承运商、运单、模式或时间信息");
            return result;
        }
        result.setCarrierCode(shipment.getCarrierCode()); result.setCarrierName(shipment.getCarrierName());
        result.setTrackingNumber(shipment.getTrackingNumber()); result.setMode(shipment.getMode());
        result.setStatus("CREATED"); result.setUpdatedAt(shipment.getCreatedAt().toInstant().toString());
        result.setUnavailableReason("仅有本订单的发货记录；承运商轨迹接口尚未接入");
        return result;
    }
}
