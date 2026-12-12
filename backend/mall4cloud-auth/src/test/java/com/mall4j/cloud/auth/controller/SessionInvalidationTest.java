package com.mall4j.cloud.auth.controller;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.auth.feign.AccountFeignController;
import com.mall4j.cloud.auth.manager.TokenStore;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.auth.model.AuthAccount;
import com.mall4j.cloud.auth.service.AuthAccountService;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class SessionInvalidationTest {

    private static final String PHONE = "13800138000";
    private static final long UID = 909L;

    @AfterEach
    void cleanContext() {
        AuthUserContext.clean();
    }

    @Test
    void logoutDeletesAllSessionsForTheCurrentIdentity() throws Exception {
        LoginController controller = new LoginController();
        TokenStore tokenStore = mock(TokenStore.class);
        PermissionFeignClient permissionClient = mock(PermissionFeignClient.class);
        setField(controller, "tokenStore", tokenStore);
        setField(controller, "permissionFeignClient", permissionClient);
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUid(UID);
        identity.setUserId(123L);
        identity.setSysType(0);
        AuthUserContext.set(identity);

        assertTrue(controller.loginOut().isSuccess());
        verify(tokenStore).deleteAllToken("0", UID);
    }

    @Test
    void disablingAnAccountDeletesItsSessionsAndLoginLockout() throws Exception {
        AccountFeignController controller = new AccountFeignController();
        AuthAccountMapper mapper = mock(AuthAccountMapper.class);
        TokenStore tokenStore = mock(TokenStore.class);
        AuthAccountService accountService = mock(AuthAccountService.class);
        setField(controller, "authAccountMapper", mapper);
        setField(controller, "tokenStore", tokenStore);
        setField(controller, "authAccountService", accountService);
        AuthAccount account = new AuthAccount();
        account.setUid(UID);
        account.setUserId(123L);
        account.setSysType(0);
        account.setStatus(1);
        account.setUsername(PHONE);
        when(mapper.getByUserIdAndScope(123L, 0, null)).thenReturn(account);

        AuthAccountDTO request = new AuthAccountDTO();
        request.setUserId(123L);
        request.setSysType(0);
        request.setUsername(PHONE);
        request.setStatus(0);

        assertTrue(controller.updateAuthAccountStatus(request).isSuccess());
        verify(tokenStore).deleteAllToken("0", UID);
        verify(accountService).clearLoginProtection(PHONE, 0);
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
