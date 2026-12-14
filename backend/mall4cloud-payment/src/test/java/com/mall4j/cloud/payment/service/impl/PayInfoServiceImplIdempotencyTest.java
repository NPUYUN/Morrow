package com.mall4j.cloud.payment.service.impl;

import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.order.feign.OrderFeignClient;
import com.mall4j.cloud.common.order.bo.PayNotifyBO;
import com.mall4j.cloud.common.rocketmq.config.RocketMqConstant;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.payment.bo.PayInfoResultBO;
import com.mall4j.cloud.payment.constant.PayStatus;
import com.mall4j.cloud.payment.mapper.PayInfoMapper;
import com.mall4j.cloud.payment.model.PayInfo;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PayInfoServiceImplIdempotencyTest {
    @Mock private PayInfoMapper payInfoMapper;
    @Mock private SegmentFeignClient segmentFeignClient;
    @Mock private OrderFeignClient orderFeignClient;
    @Mock private RocketMQTemplate orderNotifyTemplate;
    @InjectMocks private PayInfoServiceImpl service;

    @Test
    void repeatedVerifiedPaymentOnlyMarksAndNotifiesOnce() {
        PayInfoResultBO input = new PayInfoResultBO();
        input.setPayId(9L);
        input.setBizPayNo("provider-trade-9");
        input.setCallbackContent("server-verified");
        when(payInfoMapper.markPaySuccessIfUnpaid(any())).thenReturn(1, 0);
        PayInfo alreadyPaid = new PayInfo();
        alreadyPaid.setPayId(9L);
        alreadyPaid.setPayStatus(PayStatus.PAYED.value());
        when(payInfoMapper.getByPayId(9L)).thenReturn(alreadyPaid);
        SendResult sendResult = mock(SendResult.class);
        when(sendResult.getSendStatus()).thenReturn(SendStatus.SEND_OK);
        when(orderNotifyTemplate.syncSend(eq(RocketMqConstant.ORDER_NOTIFY_TOPIC), any(Message.class))).thenReturn(sendResult);

        service.paySuccess(input, List.of(101L, 202L));
        service.paySuccess(input, List.of(101L, 202L));

        verify(orderNotifyTemplate, times(1)).syncSend(eq(RocketMqConstant.ORDER_NOTIFY_TOPIC), any(Message.class));
        verify(payInfoMapper, times(2)).markPaySuccessIfUnpaid(any());
    }
}
