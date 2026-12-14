package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.dto.RefundResultEventDTO;
import com.mall4j.cloud.api.order.feign.OrderRefundFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.mapper.AftersaleRefundMapper;
import com.mall4j.cloud.payment.model.AftersaleRefundOutbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** At-least-once durable result delivery. The order receiver must deduplicate by eventId. */
@Component
public class AftersaleRefundOutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(AftersaleRefundOutboxPublisher.class);
    @Autowired private AftersaleRefundMapper mapper;
    @Autowired private OrderRefundFeignClient orderFeignClient;
    @Autowired private ObjectMapper objectMapper;

    @Scheduled(fixedDelayString = "${morrow.payment.refund-event-poll-ms:5000}")
    public void publishPending() {
        for (AftersaleRefundOutbox row : mapper.listPendingOutbox(100)) {
            try {
                RefundResultEventDTO event = objectMapper.readValue(row.getPayloadJson(), RefundResultEventDTO.class);
                ServerResponseEntity<Boolean> response = orderFeignClient.receiveRefundResult(event);
                if (response != null && response.isSuccess() && Boolean.TRUE.equals(response.getData())) {
                    mapper.markOutboxDelivered(row.getEventId());
                } else {
                    mapper.deferOutbox(row.getEventId());
                }
            } catch (Exception ex) {
                mapper.deferOutbox(row.getEventId());
                log.warn("售后退款结果通知暂未确认，保留发件箱重试；eventId={}", row.getEventId());
            }
        }
    }
}
