package com.mall4j.cloud.payment.service.checkout;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.order.dto.RefundResultEventDTO;
import com.mall4j.cloud.api.order.feign.OrderRefundFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.mapper.AftersaleRefundMapper;
import com.mall4j.cloud.payment.model.AftersaleRefundOutbox;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AftersaleRefundOutboxPublisherTest {
    @Mock private AftersaleRefundMapper mapper;
    @Mock private OrderRefundFeignClient orderFeignClient;
    @Mock private ObjectMapper objectMapper;
    @InjectMocks private AftersaleRefundOutboxPublisher publisher;

    @Test
    void deliveredEventIsAcknowledgedAndMarkedOnlyAfterOrderServiceAcceptsIt() throws Exception {
        AftersaleRefundOutbox row = new AftersaleRefundOutbox();
        row.setEventId("9301_e2"); row.setPayloadJson("stored-payload");
        RefundResultEventDTO event = new RefundResultEventDTO("9301_e2", "auth-1", "aftersale:9201",
                "9301", "SUCCEEDED", 125L, "CNY", "ALIPAY", "provider-9301", 2L,
                Instant.parse("2026-12-02T02:00:00Z"), null);
        when(mapper.listPendingOutbox(100)).thenReturn(List.of(row));
        when(objectMapper.readValue("stored-payload", RefundResultEventDTO.class)).thenReturn(event);
        when(orderFeignClient.receiveRefundResult(event)).thenReturn(ServerResponseEntity.success(Boolean.TRUE));

        publisher.publishPending();

        verify(mapper).markOutboxDelivered("9301_e2");
        verify(mapper, never()).deferOutbox("9301_e2");
    }

    @Test
    void unavailableOrderServiceLeavesEventPendingForRetry() throws Exception {
        AftersaleRefundOutbox row = new AftersaleRefundOutbox();
        row.setEventId("9301_e3"); row.setPayloadJson("stored-payload");
        RefundResultEventDTO event = new RefundResultEventDTO("9301_e3", "auth-1", "aftersale:9201",
                "9301", "UNKNOWN", 125L, "CNY", "ALIPAY", null, 3L,
                Instant.parse("2026-12-02T02:00:00Z"), "查询待恢复");
        when(mapper.listPendingOutbox(100)).thenReturn(List.of(row));
        when(objectMapper.readValue("stored-payload", RefundResultEventDTO.class)).thenReturn(event);
        when(orderFeignClient.receiveRefundResult(event)).thenReturn(ServerResponseEntity.showFailMsg("暂不可用"));

        publisher.publishPending();

        verify(mapper).deferOutbox("9301_e3");
        verify(mapper, never()).markOutboxDelivered("9301_e3");
    }
}
