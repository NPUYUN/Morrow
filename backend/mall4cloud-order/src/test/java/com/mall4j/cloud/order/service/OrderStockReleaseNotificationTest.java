package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.bo.OrderStatusBO;
import com.mall4j.cloud.common.rocketmq.config.RocketMqConstant;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.service.impl.OrderServiceImpl;
import io.seata.core.context.RootContext;
import io.seata.tm.api.transaction.TransactionHookManager;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.support.GenericMessage;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderStockReleaseNotificationTest {
    @Mock private OrderMapper orderMapper;
    @Mock private RocketMQTemplate stockMqTemplate;
    @InjectMocks private OrderServiceImpl service;

    @AfterEach void clearTransactionContext() {
        RootContext.unbind();
        TransactionHookManager.clear();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void versionedCancellationPublishesAfterGlobalCommitInsteadOfLocalBranchCommit() throws Exception {
        RootContext.bind("127.0.0.1:8091:1");
        TransactionSynchronizationManager.initSynchronization();
        when(orderMapper.cancelOrderAtVersion(501L, 7L, 1L)).thenReturn(1);
        stubAcknowledgement();

        service.cancelOrderAtVersion(501L, 7L, 1L);

        verifyNoInteractions(stockMqTemplate);
        assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
        assertEquals(1, TransactionHookManager.getHooks().size());
        TransactionHookManager.getHooks().get(0).afterCommit();
        verify(stockMqTemplate).syncSend(eq(RocketMqConstant.STOCK_UNLOCK_TOPIC),
                argThat((GenericMessage<?> message) -> message.getPayload().equals(List.of(501L))));
    }

    @Test
    void globalRollbackCannotPublishCancellationForAnOrderThatWillBeRestored() throws Exception {
        RootContext.bind("127.0.0.1:8091:2");
        when(orderMapper.cancelOrderAtVersion(501L, 7L, 1L)).thenReturn(1);

        service.cancelOrderAtVersion(501L, 7L, 1L);
        TransactionHookManager.getHooks().get(0).afterRollback();

        verifyNoInteractions(stockMqTemplate);
    }

    @Test
    void legacyBatchCancellationUsesLocalCommitWhenNoGlobalTransactionExists() {
        TransactionSynchronizationManager.initSynchronization();
        OrderStatusBO before = new OrderStatusBO(); before.setOrderId(501L); before.setStatus(1);
        when(orderMapper.getOrdersStatus(List.of(501L))).thenReturn(List.of(before));
        when(orderMapper.cancelOrders(List.of(501L))).thenReturn(1);
        stubAcknowledgement();

        service.cancelOrderAndGetCancelOrderIds(List.of(501L));

        verifyNoInteractions(stockMqTemplate);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(stockMqTemplate).syncSend(eq(RocketMqConstant.STOCK_UNLOCK_TOPIC), any(GenericMessage.class));
    }

    @Test
    void localRollbackDoesNotPublish() {
        TransactionSynchronizationManager.initSynchronization();
        when(orderMapper.cancelOrderAtVersion(501L, 7L, 1L)).thenReturn(1);

        service.cancelOrderAtVersion(501L, 7L, 1L);
        TransactionSynchronizationManager.getSynchronizations().forEach(sync ->
                sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verifyNoInteractions(stockMqTemplate);
    }

    @Test
    void notificationFailureDoesNotMisreportCommittedCancellationAsRollback() {
        RootContext.bind("127.0.0.1:8091:3");
        when(orderMapper.cancelOrderAtVersion(501L, 7L, 1L)).thenReturn(1);
        when(stockMqTemplate.syncSend(eq(RocketMqConstant.STOCK_UNLOCK_TOPIC), any(GenericMessage.class)))
                .thenThrow(new IllegalStateException("unavailable"));

        service.cancelOrderAtVersion(501L, 7L, 1L);

        assertDoesNotThrow(() -> TransactionHookManager.getHooks().get(0).afterCommit());
        verify(stockMqTemplate).syncSend(eq(RocketMqConstant.STOCK_UNLOCK_TOPIC), any(GenericMessage.class));
    }

    private void stubAcknowledgement() {
        SendResult sent = new SendResult(); sent.setSendStatus(SendStatus.SEND_OK);
        when(stockMqTemplate.syncSend(eq(RocketMqConstant.STOCK_UNLOCK_TOPIC), any(GenericMessage.class))).thenReturn(sent);
    }
}
