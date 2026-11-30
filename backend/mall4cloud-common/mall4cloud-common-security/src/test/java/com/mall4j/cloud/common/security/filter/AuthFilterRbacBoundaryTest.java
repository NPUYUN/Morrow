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

    @Test
    void fileSelfOperationsAllowAllContractIdentitiesWithoutOpeningOtherConsumerRoutes() {
        for (int sysType : new int[]{0, 1, 2}) {
            UserInfoInTokenBO actor = identity(sysType, sysType == 1 ? 77L : null);
            for (String prefix : new String[]{"", "/mall4cloud_biz"}) {
                assertTrue(filter.checkRbac(actor, prefix + "/a/files/upload-ticket", "POST"));
                assertTrue(filter.checkRbac(actor, prefix + "/a/files/123/complete", "POST"));
                assertTrue(filter.checkRbac(actor, prefix + "/a/files/123", "GET"));
                assertTrue(filter.checkRbac(actor, prefix + "/a/files/123", "DELETE"));
            }
        }
        UserInfoInTokenBO merchant = identity(1, 77L);
        assertFalse(filter.checkRbac(merchant, "/mall4cloud_order/a/aftersales", "POST"));
        assertFalse(filter.checkRbac(merchant, "/mall4cloud_product/a/reviews", "POST"));
        assertFalse(filter.checkRbac(merchant, "/mall4cloud_biz/a/files/upload-ticket", "GET"));
        assertFalse(filter.checkRbac(merchant, "/mall4cloud_biz/a/files/123/complete", "PUT"));
        assertFalse(filter.checkRbac(merchant, "/mall4cloud_biz/a/files/123/admin", "GET"));
        assertFalse(filter.checkRbac(merchant, "/mall4cloud_biz/a/files/123%2f..%2fadmin", "GET"));
        assertFalse(filter.checkRbac(identity(1, null), "/a/files/123", "GET"));
        assertFalse(filter.checkRbac(identity(1, 0L), "/a/files/123", "GET"));
        assertFalse(filter.checkRbac(identity(3, null), "/a/files/123", "GET"));
    }
}
