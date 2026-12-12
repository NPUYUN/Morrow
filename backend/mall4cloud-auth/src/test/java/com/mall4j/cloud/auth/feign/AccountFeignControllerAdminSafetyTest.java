package com.mall4j.cloud.auth.feign;

import com.mall4j.cloud.api.auth.dto.AuthAccountDTO;
import com.mall4j.cloud.api.rbac.dto.AdminRoleSafetyRequest;
import com.mall4j.cloud.api.rbac.feign.AdminRoleSafetyFeignClient;
import com.mall4j.cloud.auth.manager.TokenStore;
import com.mall4j.cloud.auth.mapper.AdminScopeGuardMapper;
import com.mall4j.cloud.auth.mapper.AuthAccountMapper;
import com.mall4j.cloud.auth.model.AuthAccount;
import com.mall4j.cloud.auth.service.AuthAccountService;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AccountFeignControllerAdminSafetyTest {
    private AccountFeignController controller;
    private AuthAccountMapper accountMapper;
    private AdminScopeGuardMapper guardMapper;
    private AdminRoleSafetyFeignClient adminSafetyClient;
    private TokenStore tokenStore;

    @BeforeEach
    void setUp() {
        controller = new AccountFeignController();
        accountMapper = mock(AuthAccountMapper.class);
        guardMapper = mock(AdminScopeGuardMapper.class);
        adminSafetyClient = mock(AdminRoleSafetyFeignClient.class);
        tokenStore = mock(TokenStore.class);
        ReflectionTestUtils.setField(controller, "authAccountMapper", accountMapper);
        ReflectionTestUtils.setField(controller, "adminScopeGuardMapper", guardMapper);
        ReflectionTestUtils.setField(controller, "adminRoleSafetyFeignClient", adminSafetyClient);
        ReflectionTestUtils.setField(controller, "tokenStore", tokenStore);
        ReflectionTestUtils.setField(controller, "authAccountService", mock(AuthAccountService.class));
        ReflectionTestUtils.setField(controller, "passwordEncoder", mock(PasswordEncoder.class));
    }

    @Test
    void disablingTheLastRoleBasedAdministratorFailsBeforeAccountOrTokenMutation() {
        AuthAccount account = account(88L, 1, 77L);
        when(accountMapper.getByUserIdAndScope(88L, 1, 77L)).thenReturn(account);
        when(adminSafetyClient.isLastEnabledAdmin(any(AdminRoleSafetyRequest.class)))
                .thenReturn(ServerResponseEntity.success(true));
        AuthAccountDTO request = statusRequest(88L, 1, 77L, 0);

        ApiV1Exception error = assertThrows(ApiV1Exception.class,
                () -> controller.updateAuthAccountStatus(request));

        assertEquals("LAST_ADMIN_PROTECTED", error.getCode());
        verify(guardMapper).touch(1, 77L);
        verify(accountMapper, never()).updateAccountInfo(any());
        verifyNoInteractions(tokenStore);
    }

    @Test
    void disablingAnotherAdminRevokesItsOldTokenSession() {
        AuthAccount account = account(89L, 1, 77L);
        when(accountMapper.getByUserIdAndScope(89L, 1, 77L)).thenReturn(account);
        when(adminSafetyClient.isLastEnabledAdmin(any(AdminRoleSafetyRequest.class)))
                .thenReturn(ServerResponseEntity.success(false));
        AuthAccountDTO request = statusRequest(89L, 1, 77L, 0);

        assertTrue(controller.updateAuthAccountStatus(request).isSuccess());

        verify(accountMapper).updateAccountInfo(argThat(updated -> updated.getUserId().equals(89L)
                && updated.getStatus().equals(0) && updated.getTenantId().equals(77L)));
        verify(tokenStore).deleteAllToken("1", account.getUid());
    }

    private AuthAccount account(long userId, int sysType, long tenantId) {
        AuthAccount account = new AuthAccount(); account.setUserId(userId); account.setUid(userId + 1000);
        account.setSysType(sysType); account.setTenantId(tenantId); account.setStatus(1); account.setIsAdmin(0);
        return account;
    }

    private AuthAccountDTO statusRequest(long userId, int sysType, long tenantId, int status) {
        AuthAccountDTO request = new AuthAccountDTO(); request.setUserId(userId); request.setSysType(sysType);
        request.setTenantId(tenantId); request.setStatus(status); return request;
    }
}
