package com.mall4j.cloud.common.security.filter;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AuthFilterRbacBoundaryTest {
    private final AuthFilter filter = new AuthFilter();

    @Test
    void consumerCannotUseRbacManagementButCanReadOnlyItsOwnSession() {
        UserInfoInTokenBO consumer = identity(0, null);
        assertFalse(filter.checkRbac(consumer, "/mall4cloud_rbac/role/list", "GET"));
        assertFalse(filter.checkRbac(consumer, "/mall4cloud_rbac/menu/page", "GET"));
        assertTrue(filter.checkRbac(consumer, "/mall4cloud_rbac/session", "GET"));
        assertFalse(filter.checkRbac(consumer, "/mall4cloud_rbac/session", "POST"));
    }

    @Test
    void merchantSelfSessionRequiresAValidTokenTenant() {
        assertFalse(filter.checkRbac(identity(1, null), "/mall4cloud_rbac/session", "GET"));
        assertTrue(filter.checkRbac(identity(1, 77L), "/mall4cloud_rbac/session", "GET"));
    }

    private UserInfoInTokenBO identity(int sysType, Long tenantId) {
        UserInfoInTokenBO identity = new UserInfoInTokenBO();
        identity.setUserId(90L); identity.setSysType(sysType); identity.setTenantId(tenantId);
        return identity;
    }
}
