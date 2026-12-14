package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.rbac.util.GlobalPermissionCacheInvalidation;
import com.mall4j.cloud.rbac.mapper.MenuPermissionMapper;
import com.mall4j.cloud.rbac.service.impl.MenuPermissionServiceImpl;
import io.seata.core.context.RootContext;
import io.seata.tm.api.transaction.TransactionHook;
import io.seata.tm.api.transaction.TransactionHookManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PermissionInvalidationTest {
    @AfterEach void cleanup() { RootContext.unbind(); TransactionHookManager.clear(); }

    @Test void globalCommitAndRollbackBothInvalidateWithoutAnEarlyCallback() {
        AtomicInteger calls = new AtomicInteger();
        RootContext.bind("test-global-permission-change");
        GlobalPermissionCacheInvalidation.afterCompletion(calls::incrementAndGet);
        List<TransactionHook> hooks = TransactionHookManager.getHooks();
        assertEquals(1, hooks.size()); assertEquals(0, calls.get());
        hooks.get(0).afterCommit(); assertEquals(1, calls.get());
        hooks.get(0).afterRollback(); assertEquals(2, calls.get());
    }

    @Test void noGlobalTransactionDoesNotRegisterAGlobalCallback() {
        AtomicInteger calls = new AtomicInteger();
        GlobalPermissionCacheInvalidation.afterCompletion(calls::incrementAndGet);
        assertTrue(TransactionHookManager.getHooks().isEmpty()); assertEquals(0, calls.get());
    }

    @Test void authorizationReadsTheDatabaseAgainAfterABranchRollback() {
        MenuPermissionMapper mapper = mock(MenuPermissionMapper.class);
        MenuPermissionServiceImpl service = new MenuPermissionServiceImpl();
        ReflectionTestUtils.setField(service, "menuPermissionMapper", mapper);
        when(mapper.listPermissionByUserIdAndSysType(88L, 1, 77L))
                .thenReturn(List.of("adm-role:delete"), List.of("order:read"));
        assertEquals(List.of("adm-role:delete"), service.listUserPermissions(88L, 1, 77L, false));
        assertEquals(List.of("order:read"), service.listUserPermissions(88L, 1, 77L, false));
        verify(mapper, times(2)).listPermissionByUserIdAndSysType(88L, 1, 77L);
    }
}
