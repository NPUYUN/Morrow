package com.mall4j.cloud.rbac.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.common.cache.constant.CacheNames;
import com.mall4j.cloud.common.security.AuthUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ManagementPermissionSearchTest {
    private JdbcTemplate jdbc;
    private ManagementPermissionService service;

    @BeforeEach
    void setUp() {
        var dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE menu_permission(menu_permission_id BIGINT PRIMARY KEY,menu_id BIGINT,biz_type INT,name VARCHAR(100),uri VARCHAR(300),method INT,permission VARCHAR(100),version INT DEFAULT 1,update_time TIMESTAMP)");
        jdbc.update("INSERT INTO menu_permission(menu_permission_id,menu_id,biz_type,name,uri,method,permission) VALUES(1,11,1,'订单列表','/mall4cloud_order/m/order/page',1,'order:read'),(2,22,2,'会员列表','/mall4cloud_user/p/members/page',1,'member:read'),(3,22,2,'积分调整','/mall4cloud_user/p/points/adjust',2,'points:write')");
        var identity = new UserInfoInTokenBO();
        identity.setUserId(90L); identity.setSysType(2); identity.setTenantId(0L);
        AuthUserContext.set(identity);
        service = new ManagementPermissionService(jdbc,
                new ConcurrentMapCacheManager(CacheNames.URI_PERMISSION_KEY, CacheNames.USER_PERMISSIONS_KEY, CacheNames.MENU_ID_LIST_KEY));
    }

    @AfterEach
    void cleanIdentity() { AuthUserContext.clean(); }

    @Test
    void keywordFiltersThePageAndCountAcrossResourceFieldsAndCatalogScope() {
        var pathMatch = service.page(1, 1, 1, "order/page");
        assertEquals(1L, pathMatch.get("total"));
        assertEquals(1L, pathMatch.get("pages"));
        assertEquals(1, ((List<?>) pathMatch.get("list")).size());
        var permissionMatch = service.page(1, 10, 2, "points:write");
        assertEquals(1L, permissionMatch.get("total"));
        var missing = service.page(1, 10, 2, "DF28-P-NO-MATCH-9999");
        assertEquals(0L, missing.get("total"));
        assertEquals(0L, missing.get("pages"));
        assertTrue(((List<?>) missing.get("list")).isEmpty());
        assertEquals(2L, service.page(1, 10, 2, null).get("total"));
    }
}
