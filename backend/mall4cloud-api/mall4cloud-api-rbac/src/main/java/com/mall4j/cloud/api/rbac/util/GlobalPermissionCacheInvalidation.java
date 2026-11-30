package com.mall4j.cloud.api.rbac.util;

import io.seata.core.context.RootContext;
import io.seata.tm.api.transaction.TransactionHookAdapter;
import io.seata.tm.api.transaction.TransactionHookManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Final invalidation must run at the global initiator, beyond an AT branch commit. */
public final class GlobalPermissionCacheInvalidation {
    private static final Logger LOG = LoggerFactory.getLogger(GlobalPermissionCacheInvalidation.class);

    private GlobalPermissionCacheInvalidation() { }

    public static void afterCompletion(Runnable invalidation) {
        if (!RootContext.inGlobalTransaction()) return;
        TransactionHookManager.registerHook(new TransactionHookAdapter() {
            @Override public void afterCommit() { invalidate(); }
            @Override public void afterRollback() { invalidate(); }

            private void invalidate() {
                try {
                    invalidation.run();
                } catch (RuntimeException exception) {
                    // Authoritative authorization/session reads bypass this cache.
                    LOG.warn("Global permission cache invalidation failed", exception);
                }
            }
        });
    }
}
