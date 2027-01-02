package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.model.OrderShipment;
import com.mall4j.cloud.order.vo.app.ConsumerLogisticsVO;
import com.mall4j.cloud.order.vo.merchant.LogisticsVO;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** Projects persisted shipment facts; it does not invent carrier scan events. */
public class MerchantShipmentTimelineService {
    private MerchantShipmentTimelineService() { }

    public static LogisticsVO build(OrderShipment shipment, Date confirmedAt) {
        LogisticsVO result = new LogisticsVO();
        result.setEvents(List.of());
        if (shipment == null) {
            result.setStatus("UNAVAILABLE");
            result.setUnavailableReason("尚无本店已保存的发货记录");
            return result;
        }
        if (shipment.getOrderId() == null || shipment.getShopId() == null
                || shipment.getCarrierCode() == null || shipment.getCarrierName() == null
                || shipment.getTrackingNumber() == null || shipment.getMode() == null
                || shipment.getCreatedAt() == null) {
            result.setStatus("UNAVAILABLE");
            result.setUnavailableReason("已保存的发货记录字段不完整，无法生成物流时间线");
            return result;
        }

        List<ConsumerLogisticsVO.LogisticsEvent> events = new ArrayList<>();
        Date updatedAt = shipment.getCreatedAt();
        if (confirmedAt != null && !confirmedAt.before(shipment.getCreatedAt())) {
            events.add(new ConsumerLogisticsVO.LogisticsEvent(
                    confirmedAt.toInstant().toString(), "DELIVERED", "买家确认收货/系统记录", ""));
            updatedAt = confirmedAt;
        }
        events.add(new ConsumerLogisticsVO.LogisticsEvent(
                shipment.getCreatedAt().toInstant().toString(), "CREATED", "本店发货记录已创建", ""));
        result.setCarrierCode(shipment.getCarrierCode());
        result.setCarrierName(shipment.getCarrierName());
        result.setTrackingNumber(shipment.getTrackingNumber());
        result.setMode(shipment.getMode());
        result.setStatus(events.get(0).status());
        result.setUpdatedAt(updatedAt);
        result.setEvents(new ArrayList<>(events));
        result.setUnavailableReason("仅有本系统发货记录；承运商揽收和运输轨迹接口尚未接入");
        return result;
    }
}
