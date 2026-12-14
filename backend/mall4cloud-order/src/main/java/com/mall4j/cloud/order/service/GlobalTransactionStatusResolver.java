package com.mall4j.cloud.order.service;

import io.seata.tm.api.GlobalTransactionContext;
import org.springframework.stereotype.Component;

/** Read-only status lookup used to recover globally gated outbox rows after process loss. */
@Component
public class GlobalTransactionStatusResolver {
    public String status(String xid) {
        try {
            return GlobalTransactionContext.reload(xid).getStatus().name();
        } catch (Exception ex) {
            throw new IllegalStateException("Global transaction status is unavailable", ex);
        }
    }
}
