package com.mall4j.cloud.common.security;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BusinessAccessTest {
    private final PermissionFeignClient permissions = mock(PermissionFeignClient.class);
    private final BusinessAccess access = new BusinessAccess(permissions);
    private UserInfoInTokenBO actor;

    @BeforeEach void identity() {
        actor = new UserInfoInTokenBO(); actor.setUserId(22L); actor.setSysType(2); actor.setIsAdmin(0);
        AuthUserContext.set(actor);
        ReflectionTestUtils.setField(access, "applicationName", "mall4cloud-user");
    }
    @AfterEach void clean() { AuthUserContext.clean(); }

    @Test void allowedResourceRetainsTokenIdentityExactMethodAndServiceOwner() {
        when(permissions.checkPermission(22L, 2, "/mall4cloud_user/p/members", 0, null, 3))
                .thenReturn(ServerResponseEntity.success(true));
        assertSame(actor, access.require(2, "/p/members", 3));
        verify(permissions).checkPermission(22L, 2, "/mall4cloud_user/p/members", 0, null, 3);
    }

    @Test void explicitPermissionDenialDoesNotReadAsAServiceFailure() {
        when(permissions.checkPermission(anyLong(), anyInt(), anyString(), anyInt(), isNull(), anyInt()))
                .thenReturn(ServerResponseEntity.success(false));
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class, () -> access.require(2, "/p/members", 1)).getCode());
    }

    @Test void absentOrFailedPermissionServiceFailsClosedAsUnavailable() {
        assertEquals("SERVICE_UNAVAILABLE", assertThrows(ApiV1Exception.class, () -> access.require(2, "/p/members", 1)).getCode());
        when(permissions.checkPermission(anyLong(), anyInt(), anyString(), anyInt(), isNull(), anyInt()))
                .thenThrow(new IllegalStateException("transport unavailable"));
        assertEquals("SERVICE_UNAVAILABLE", assertThrows(ApiV1Exception.class, () -> access.require(2, "/p/members", 1)).getCode());
    }

    @Test void wrongIdentityAndTenantNeverAskForAnExpandedPermission() {
        actor.setSysType(1); actor.setTenantId(52L);
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class, () -> access.require(2, "/p/members", 1)).getCode());
        actor.setSysType(2); actor.setTenantId(52L);
        assertEquals("FORBIDDEN", assertThrows(ApiV1Exception.class, () -> access.require(2, "/p/members", 1)).getCode());
        verifyNoInteractions(permissions);
    }
}
