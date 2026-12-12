package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.auth.feign.AccountFeignClient;
import com.mall4j.cloud.api.rbac.feign.UserRoleFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.multishop.mapper.ShopUserMapper;
import com.mall4j.cloud.multishop.model.ShopUser;
import com.mall4j.cloud.multishop.service.impl.ShopUserServiceImpl;
import com.mall4j.cloud.multishop.vo.ShopUserVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ShopUserMutationOrderTest {
    private final ShopUserMapper mapper = mock(ShopUserMapper.class);
    private final AccountFeignClient accounts = mock(AccountFeignClient.class);
    private final UserRoleFeignClient roles = mock(UserRoleFeignClient.class);
    private final ShopUserServiceImpl service = new ShopUserServiceImpl();

    @BeforeEach void setup() {
        ReflectionTestUtils.setField(service, "shopUserMapper", mapper);
        ReflectionTestUtils.setField(service, "accountFeignClient", accounts);
        ReflectionTestUtils.setField(service, "userRoleFeignClient", roles);
        UserInfoInTokenBO actor = new UserInfoInTokenBO(); actor.setUserId(88L); actor.setSysType(1); actor.setTenantId(77L);
        AuthUserContext.set(actor);
        ShopUserVO existing = new ShopUserVO(); existing.setShopUserId(88L); existing.setShopId(77L);
        existing.setVersion(1); existing.setStatus(1); existing.setHasAccount(1);
        when(mapper.lockByUserId(88L, 77L)).thenReturn(existing);
    }

    @AfterEach void cleanup() { AuthUserContext.clean(); }

    @Test void selfDisableFinishesRoleRpcBeforeRevokingTheAccessToken() {
        when(roles.updateByUserIdAndSysType(any())).thenReturn(ServerResponseEntity.success());
        when(accounts.updateAuthAccountStatus(any())).thenReturn(ServerResponseEntity.success());
        service.update(disabled(), List.of(12L));
        var order = inOrder(roles, accounts);
        order.verify(roles).updateByUserIdAndSysType(argThat(dto -> dto.getUserId() == 88L && dto.getTenantId() == 77L));
        order.verify(accounts).updateAuthAccountStatus(argThat(dto -> dto.getUserId() == 88L && dto.getStatus() == 0));
        order.verifyNoMoreInteractions();
    }

    @Test void selfDeleteRevokesRolesBeforeDeletingAuthAndThenOnlyDeletesTheLocalEmployee() {
        when(roles.deleteByUserIdAndSysType(any())).thenReturn(ServerResponseEntity.success());
        when(accounts.deleteByUserIdAndSysType(any())).thenReturn(ServerResponseEntity.success());
        service.deleteById(88L);
        var order = inOrder(roles, accounts, mapper);
        order.verify(mapper).lockByUserId(88L, 77L);
        order.verify(roles).deleteByUserIdAndSysType(any());
        order.verify(accounts).deleteByUserIdAndSysType(any());
        order.verify(mapper).deleteById(88L, 77L);
        order.verify(mapper).audit(88L,88L,"DELETE",1);
        order.verify(mapper).auditProjection(88L,88L,"DELETE",1,77L);
        order.verifyNoMoreInteractions();
    }

    @Test void roleAdministratorProtectionStopsBeforeAnyAccountRevocation() {
        when(roles.updateByUserIdAndSysType(any())).thenReturn(ServerResponseEntity.fail("LAST_ADMIN_PROTECTED", "拒绝"));
        ApiV1Exception failure = assertThrows(ApiV1Exception.class, () -> service.update(disabled(), List.of()));
        assertEquals("LAST_ADMIN_PROTECTED", failure.getCode());
        verifyNoInteractions(accounts);
    }

    private ShopUser disabled() {
        ShopUser user = new ShopUser(); user.setShopUserId(88L); user.setShopId(77L); user.setVersion(1); user.setStatus(0); return user;
    }
}
