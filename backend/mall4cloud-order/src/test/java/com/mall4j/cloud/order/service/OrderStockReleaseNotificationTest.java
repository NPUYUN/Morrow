package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.order.bo.OrderStatusBO;
import com.mall4j.cloud.common.rocketmq.config.RocketMqConstant;
import com.mall4j.cloud.order.mapper.OrderMapper;
import com.mall4j.cloud.order.service.impl.OrderServiceImpl;
import io.seata.core.context.RootContext;
import io.seata.core.exception.TransactionException;
import io.seata.core.model.GlobalStatus;
import io.seata.tm.api.GlobalTransaction;
import io.seata.tm.api.GlobalTransactionContext;
import io.seata.tm.api.GlobalTransactionRole;
import io.seata.tm.api.TransactionalExecutor;
import io.seata.tm.api.TransactionalTemplate;
import io.seata.tm.api.transaction.Propagation;
import io.seata.tm.api.transaction.RollbackRule;
import io.seata.tm.api.transaction.TransactionInfo;
import io.seata.tm.api.transaction.TransactionHookManager;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.support.GenericMessage;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderStockReleaseNotificationTest {
    @Mock private OrderMapper orderMapper;
    @Mock private RocketMQTemplate stockMqTemplate;
    @Mock private CommercialSettlementService commercialSettlement;
    @Mock private ConsumerMessageOutbox consumerMessages;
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

    @Test
    void realSeataParticipantCleanupDropsItsInnerHookBeforeTheOwnerCommits() throws Throwable {
        when(orderMapper.cancelOrderAtVersion(501L, 7L, 1L)).thenReturn(1);

        runOwner(() -> {
            executeTemplate(() -> {
                service.cancelOrderAtVersion(501L, 7L, 1L);
                assertEquals(1, TransactionHookManager.getHooks().size());
            });
            // This is actual Seata 2.0 TransactionalTemplate Participant cleanup,
            // not a manually simulated hook clear or an assumed framework action.
            assertNotNull(RootContext.getXID());
            assertTrue(TransactionHookManager.getHooks().isEmpty());
        }, Completion.COMMIT);

        verifyNoInteractions(stockMqTemplate);
    }

    @Test
    void ownerRegistrationAfterTheRealParticipantReturnsPublishesOnlyAtConfirmedCommit() throws Throwable {
        when(orderMapper.cancelOrderAtVersion(501L, 7L, 1L)).thenReturn(1);
        stubAcknowledgement();

        runOwner(() -> {
            executeTemplate(() -> service.cancelOrderAtVersion(501L, 7L, 1L));
            assertTrue(TransactionHookManager.getHooks().isEmpty());
            service.notifyStockReleaseAfterCommit(List.of(501L));
            verifyNoInteractions(stockMqTemplate);
        }, Completion.COMMIT);

        verify(stockMqTemplate, times(1)).syncSend(eq(RocketMqConstant.STOCK_UNLOCK_TOPIC),
                argThat((GenericMessage<?> message) -> message.getPayload().equals(List.of(501L))));
        assertTrue(TransactionHookManager.getHooks().isEmpty());
    }

    @Test
    void realOwnerRollbackAfterParticipantReturnsCannotPublish() {
        when(orderMapper.cancelOrderAtVersion(501L, 7L, 1L)).thenReturn(1);

        var failure = assertThrows(TransactionalExecutor.ExecutionException.class, () -> runOwner(() -> {
            executeTemplate(() -> service.cancelOrderAtVersion(501L, 7L, 1L));
            service.notifyStockReleaseAfterCommit(List.of(501L));
            throw new IllegalStateException("later owning transaction work failed");
        }, Completion.ROLLBACK));

        assertEquals(TransactionalExecutor.Code.RollbackDone, failure.getCode());
        assertInstanceOf(IllegalStateException.class, failure.getOriginalException());
        verify(orderMapper).cancelOrderAtVersion(501L, 7L, 1L);
        verifyNoInteractions(stockMqTemplate);
        assertTrue(TransactionHookManager.getHooks().isEmpty());
    }

    @Test
    void realOwnerCommitTransportUnknownAfterParticipantReturnsCannotPublish() {
        when(orderMapper.cancelOrderAtVersion(501L, 7L, 1L)).thenReturn(1);

        var failure = assertThrows(TransactionalExecutor.ExecutionException.class, () -> runOwner(() -> {
            executeTemplate(() -> service.cancelOrderAtVersion(501L, 7L, 1L));
            service.notifyStockReleaseAfterCommit(List.of(501L));
        }, Completion.UNKNOWN));

        assertEquals(TransactionalExecutor.Code.CommitFailure, failure.getCode());
        verify(orderMapper).cancelOrderAtVersion(501L, 7L, 1L);
        verifyNoInteractions(stockMqTemplate);
        assertTrue(TransactionHookManager.getHooks().isEmpty());
    }

    private enum Completion { COMMIT, ROLLBACK, UNKNOWN }
    @FunctionalInterface private interface Work { void run() throws Throwable; }

    private void executeTemplate(Work work) throws Throwable {
        var info = new TransactionInfo();
        info.setName("stock-release-hook-regression"); info.setTimeOut(30_000);
        info.setPropagation(Propagation.REQUIRED);
        info.setRollbackRules(Set.of(new RollbackRule(Throwable.class)));
        new TransactionalTemplate().execute(new TransactionalExecutor() {
            @Override public Object execute() throws Throwable { work.run(); return null; }
            @Override public TransactionInfo getTransactionInfo() { return info; }
        });
    }

    private void runOwner(Work work, Completion completion) throws Throwable {
        // Mock the transaction lookup/TC boundary, not the template. Calling real
        // GlobalTransactionContext factories initializes DefaultGlobalTransaction's
        // external ConfigurationFactory before Boot has provided any environment.
        // Both roles still execute the real Seata template and participant cleanup.
        GlobalTransaction owner = mock(GlobalTransaction.class, withSettings()
                .strictness(org.mockito.quality.Strictness.LENIENT));
        when(owner.getGlobalTransactionRole()).thenReturn(GlobalTransactionRole.Launcher);
        when(owner.getCreateTime()).thenReturn(System.currentTimeMillis());
        when(owner.getLocalStatus()).thenReturn(completion == Completion.ROLLBACK ? GlobalStatus.Rollbacked : GlobalStatus.Committed);
        doAnswer(call -> { RootContext.bind("127.0.0.1:8091:hook-owner"); return null; })
                .when(owner).begin(anyInt(), anyString());
        doAnswer(call -> {
            if (completion == Completion.UNKNOWN) throw new TransactionException("TC response unavailable");
            RootContext.unbind(); return null;
        }).when(owner).commit();
        doAnswer(call -> { RootContext.unbind(); return null; }).when(owner).rollback();
        GlobalTransaction participant = mock(GlobalTransaction.class, withSettings()
                .strictness(org.mockito.quality.Strictness.LENIENT));
        when(participant.getGlobalTransactionRole()).thenReturn(GlobalTransactionRole.Participant);
        when(participant.getXid()).thenReturn("127.0.0.1:8091:hook-owner");
        try (MockedStatic<GlobalTransactionContext> transactions = mockStatic(GlobalTransactionContext.class)) {
            transactions.when(GlobalTransactionContext::getCurrent)
                    .thenAnswer(call -> RootContext.getXID() == null ? null : participant);
            transactions.when(GlobalTransactionContext::getCurrentOrCreate)
                    .thenAnswer(call -> RootContext.getXID() == null ? owner : participant);
            executeTemplate(work);
        }
    }

    private void stubAcknowledgement() {
        SendResult sent = new SendResult(); sent.setSendStatus(SendStatus.SEND_OK);
        when(stockMqTemplate.syncSend(eq(RocketMqConstant.STOCK_UNLOCK_TOPIC), any(GenericMessage.class))).thenReturn(sent);
    }
}
