package com.mall4j.cloud.platform.service;

import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.rbac.feign.UserRoleFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.platform.mapper.SysUserMapper;
import com.mall4j.cloud.platform.model.SysUser;
import com.mall4j.cloud.platform.service.impl.SysUserServiceImpl;
import com.mall4j.cloud.platform.vo.SysUserVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SysUserMutationOrderTest {
    private final SysUserMapper mapper = mock(SysUserMapper.class);
    private final AccountFeignClient accounts = mock(AccountFeignClient.class);
    private final UserRoleFeignClient roles = mock(UserRoleFeignClient.class);
    private final SysUserServiceImpl service = new SysUserServiceImpl();

    @BeforeEach void setup() {
        var actor=new com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO();actor.setUserId(88L);actor.setSysType(2);
        com.mall4j.cloud.common.security.AuthUserContext.set(actor);
        ReflectionTestUtils.setField(service, "sysUserMapper", mapper);
        ReflectionTestUtils.setField(service, "accountFeignClient", accounts);
        ReflectionTestUtils.setField(service, "userRoleFeignClient", roles);
        SysUserVO existing = new SysUserVO(); existing.setSysUserId(88L); existing.setVersion(1); existing.setStatus(1); existing.setHasAccount(1);
        when(mapper.lockByUserId(88L)).thenReturn(existing);
    }

    @org.junit.jupiter.api.AfterEach void cleanup() { com.mall4j.cloud.common.security.AuthUserContext.clean(); }

    @Test void selfDisableFinishesRoleRpcBeforeRevokingTheAccessToken() {
        when(roles.updateByUserIdAndSysType(any())).thenReturn(ServerResponseEntity.success());
        when(accounts.updateAuthAccountStatus(any())).thenReturn(ServerResponseEntity.success());
        service.update(disabled(), List.of(12L));
        var order = inOrder(roles, accounts);
        order.verify(roles).updateByUserIdAndSysType(argThat(dto -> dto.getUserId() == 88L && dto.getSysType() == 2 && dto.getTenantId() == null));
        order.verify(accounts).updateAuthAccountStatus(argThat(dto -> dto.getUserId() == 88L && dto.getStatus() == 0));
        order.verifyNoMoreInteractions();
    }

    @Test void selfDeleteRevokesRolesBeforeDeletingAuthAndThenOnlyDeletesTheLocalEmployee() {
        when(roles.deleteByUserIdAndSysType(any())).thenReturn(ServerResponseEntity.success());
        when(accounts.deleteByUserIdAndSysType(any())).thenReturn(ServerResponseEntity.success());
        service.deleteById(88L);
        var order = inOrder(roles, accounts, mapper);
        order.verify(mapper).lockByUserId(88L);
        order.verify(roles).deleteByUserIdAndSysType(any());
        order.verify(accounts).deleteByUserIdAndSysType(any());
        order.verify(mapper).deleteById(88L);
        order.verify(mapper).audit(88L,88L,"DELETE",1);
        order.verify(mapper).auditProjection(88L,88L,"DELETE",1,0L);
        order.verifyNoMoreInteractions();
    }

    @Test void roleAdministratorProtectionStopsBeforeAnyAccountRevocation() {
        when(roles.updateByUserIdAndSysType(any())).thenReturn(ServerResponseEntity.fail("LAST_ADMIN_PROTECTED", "拒绝"));
        ApiV1Exception failure = assertThrows(ApiV1Exception.class, () -> service.update(disabled(), List.of()));
        assertEquals("LAST_ADMIN_PROTECTED", failure.getCode());
        verifyNoInteractions(accounts);
    }

    private SysUser disabled() {
        SysUser user = new SysUser(); user.setSysUserId(88L); user.setVersion(1); user.setStatus(0); return user;
    }
}
