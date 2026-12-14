package com.mall4j.cloud.rbac.feign;

import com.mall4j.cloud.rbac.service.MenuPermissionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TakeoverRouteGrantTest {
    @ParameterizedTest
    @CsvSource({
        "mall4cloud_user,/p/members/page,1,2,member:read",
        "mall4cloud_user,/p/members/123,3,2,member:write",
        "mall4cloud_user,/p/member-levels,1,2,member:read",
        "mall4cloud_user,/p/member-levels,2,2,member:write",
        "mall4cloud_user,/p/member-levels,3,2,member:write",
        "mall4cloud_user,/m/member-levels,1,1,member-level:read",
        "mall4cloud_product,/p/exchanges/page,1,2,p-exchange:read",
        "mall4cloud_product,/p/exchanges,2,2,p-exchange:write",
        "mall4cloud_product,/p/exchanges,3,2,p-exchange:write",
        "mall4cloud_product,/p/exchanges,4,2,p-exchange:delete",
        "mall4cloud_payment,/p/balance/accounts/123,1,2,balance:read",
        "mall4cloud_payment,/p/balance/test-credits,2,2,balance:test-credit",
        "mall4cloud_multishop,/p/shop_applications/page,1,2,application:read",
        "mall4cloud_multishop,/p/shop_applications/123,1,2,application:read",
        "mall4cloud_multishop,/p/shop_applications/123/qualifications/456,1,2,application:read",
        "mall4cloud_multishop,/p/shop_applications/123/review,2,2,application:review",
        "mall4cloud_multishop,/m/shop_detail/info,1,1,shop:read",
        "mall4cloud_multishop,/m/shop_detail/info,3,1,shop:write",
        "mall4cloud_multishop,/platform/shop_detail/page,1,2,shop:read",
        "mall4cloud_multishop,/platform/shop_detail/update_shop,3,2,shop:write",
        "mall4cloud_multishop,/platform/shop_detail/reset_shop_password,3,2,shop:account",
        "mall4cloud_multishop,/platform/shops/123/business-status,2,2,shop:status",
        "mall4cloud_platform,/p/monitoring,1,2,monitor:read",
        "mall4cloud_multishop,/m/dashboard,1,1,dashboard:read",
        "mall4cloud_platform,/p/dashboard,1,2,dashboard:read"
    })
    void sameGrantForLocalAndQualifiedPathsWithoutExpandingRole(String service,String path,int method,int type,String permission) {
        for (String uri : List.of(path,"/"+service+path)) {
            var grant = TakeoverRouteGrant.resolve(uri,method,type);
            assertTrue(grant.matched()); assertEquals(permission,grant.permission());
            assertNull(TakeoverRouteGrant.resolve(uri,method,0).permission());
            assertNull(TakeoverRouteGrant.resolve(uri,method,type==1?2:1).permission());
            assertNull(TakeoverRouteGrant.resolve(uri,9,type).permission());
        }
        assertNull(TakeoverRouteGrant.resolve("/mall4cloud_auth"+path,method,type).permission());
    }

    @Test void readGrantCannotAuthorizeMemberEditsOrTestMoney() {
        var service=mock(MenuPermissionService.class);
        when(service.listUserPermissions(9L,2,null,false)).thenReturn(List.of("member:read","balance:read"));
        var controller=new PermissionFeignController(); ReflectionTestUtils.setField(controller,"menuPermissionService",service);
        assertTrue(controller.checkPermission(9L,2,"/p/member-levels",0,null,1).isSuccess());
        assertFalse(controller.checkPermission(9L,2,"/p/member-levels",0,null,2).isSuccess());
        assertFalse(controller.checkPermission(9L,2,"/mall4cloud_user/p/members/1",0,null,3).isSuccess());
        assertFalse(controller.checkPermission(9L,2,"/p/balance/test-credits",0,null,2).isSuccess());
    }

    @Test void alternateMethodsAndUnknownFamiliesStayClosed() {
        assertNull(TakeoverRouteGrant.resolve("/p/exchanges/page",2,2).permission());
        assertNull(TakeoverRouteGrant.resolve("/p/shop_applications/1/review",1,2).permission());
        assertNull(TakeoverRouteGrant.resolve("/m/member-levels",3,1).permission());
        assertFalse(TakeoverRouteGrant.resolve("/platform/shop_detail/create_shop",2,2).matched());
        assertFalse(TakeoverRouteGrant.resolve("/p/unregistered",1,2).matched());
    }
}
