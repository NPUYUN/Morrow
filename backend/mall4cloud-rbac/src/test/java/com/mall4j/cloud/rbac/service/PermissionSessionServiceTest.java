package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.exception.ApiV1Exception;
import com.mall4j.cloud.rbac.mapper.PermissionSessionMapper;
import com.mall4j.cloud.rbac.mapper.PermissionSessionMapper.SessionMenuPermissionRow;
import com.mall4j.cloud.rbac.mapper.PermissionSessionMapper.SessionMenuRow;
import com.mall4j.cloud.rbac.mapper.PermissionVersionMapper;
import com.mall4j.cloud.rbac.mapper.UserRoleMapper;
import com.mall4j.cloud.rbac.vo.PermissionSessionVO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PermissionSessionServiceTest {
    @Mock private PermissionSessionMapper mapper;
    @Mock private UserRoleMapper userRoleMapper;
    @Mock private PermissionVersionMapper versionMapper;

    @Test
    void platformSessionUsesBusinessEmployeeIdAndNullTenantSentinelWithScopedMenus() {
        PermissionSessionService service = new PermissionSessionService(mapper, userRoleMapper, versionMapper);
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(1201L); identity.setUid(9988L); identity.setSysType(2); identity.setTenantId(null); identity.setIsAdmin(0);
        when(versionMapper.get(1201L, 2, null)).thenReturn(7);
        when(userRoleMapper.getRoleIdsByScope(1201L, 2, null)).thenReturn(List.of(4101L));
        SessionMenuRow parent = menu(20L, 0L, "Orders", 2);
        SessionMenuRow child = menu(21L, 20L, "OrderList", 2);
        when(mapper.listEnabledMenus(2)).thenReturn(List.of(parent, child));
        when(mapper.listGrantedMenuIds(1201L, 2, null)).thenReturn(List.of(21L));
        SessionMenuPermissionRow permission = new SessionMenuPermissionRow(); permission.setMenuId(21L); permission.setPermission("order:read");
        when(mapper.listGrantedMenuPermissions(1201L, 2, null)).thenReturn(List.of(permission));

        PermissionSessionVO session = service.current(identity);

        assertEquals(2, session.getSysType());
        assertEquals("0", session.getTenantId());
        assertEquals("1201", session.getEmployeeId());
        assertNotEquals("9988", session.getEmployeeId());
        assertEquals(List.of("4101"), session.getRoleIds());
        assertEquals(List.of("order:read"), session.getPermissions());
        assertEquals(7, session.getPermissionVersion());
        assertEquals("20", session.getMenus().get(0).getMenuId());
        assertEquals("21", session.getMenus().get(0).getChildren().get(0).getMenuId());
    }

    @Test
    void consumerGetsAnEmptyManagementPermissionSessionAndMerchantNeedsTenant() {
        PermissionSessionService service = new PermissionSessionService(mapper, userRoleMapper, versionMapper);
        UserInfoInTokenBO consumer = new UserInfoInTokenBO(); consumer.setUserId(7L); consumer.setSysType(0); consumer.setTenantId(null);
        PermissionSessionVO session = service.current(consumer);
        assertEquals("7", session.getEmployeeId());
        assertTrue(session.getRoleIds().isEmpty());
        assertTrue(session.getMenus().isEmpty());
        assertTrue(session.getPermissions().isEmpty());

        UserInfoInTokenBO malformedMerchant = new UserInfoInTokenBO();
        malformedMerchant.setUserId(8L); malformedMerchant.setSysType(1); malformedMerchant.setTenantId(null);
        ApiV1Exception error = assertThrows(ApiV1Exception.class, () -> service.current(malformedMerchant));
        assertEquals("FORBIDDEN", error.getCode());
        verifyNoInteractions(mapper, userRoleMapper);
    }

    private SessionMenuRow menu(long id, long parent, String name, int sysType) {
        SessionMenuRow row = new SessionMenuRow(); row.setMenuId(id); row.setParentId(parent);
        row.setName(name); row.setTitle(name); row.setStatus(1); row.setSysType(sysType); row.setVersion(1); row.setSeq((int) id);
        return row;
    }
}
