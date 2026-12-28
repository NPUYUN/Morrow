package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.multishop.service.ActivityManagementService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ActivityManagementPageSearchTest {
    private JdbcTemplate jdbc;
    private ActivityManagementService service;

    @BeforeEach
    void setUp() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE morrow_marketing_activity(activity_id BIGINT PRIMARY KEY,shop_id BIGINT,owner_scope VARCHAR(20),name VARCHAR(100),banner_file_id BIGINT,banner_url VARCHAR(500),starts_at TIMESTAMP,ends_at TIMESTAMP,status VARCHAR(20),version INT)");
        jdbc.execute("CREATE TABLE morrow_marketing_activity_sku(activity_id BIGINT,sku_id BIGINT,activity_price_fee BIGINT,activity_stock INT,reserved_stock INT,sold_stock INT,per_user_limit INT)");
        var permissions = new PermissionFeignClient() {
            @Override
            public ServerResponseEntity<Boolean> checkPermission(Long userId, Integer sysType, String uri,
                    Integer isAdmin, Long tenantId, Integer method) {
                return ServerResponseEntity.success(Boolean.TRUE);
            }
            @Override
            public ServerResponseEntity<Void> clearUserPermissionsCache(com.mall4j.cloud.api.rbac.dto.ClearUserPermissionsCacheDTO request) {
                return ServerResponseEntity.success();
            }
        };
        service = new ActivityManagementService(jdbc, permissions, null, null, null, null);
    }

    @AfterEach
    void cleanIdentity() { AuthUserContext.clean(); }

    private void identity(int sysType, Long tenant) {
        var user = new UserInfoInTokenBO();
        user.setUserId(71L); user.setSysType(sysType); user.setTenantId(tenant); user.setIsAdmin(0);
        AuthUserContext.set(user);
    }

    private void activity(long id, Long shop, String scope, String name) {
        jdbc.update("INSERT INTO morrow_marketing_activity VALUES(?,?,?,?,?,?,?,?,?,?)", id, shop, scope, name,
                100L, "https://fixture.invalid/banner", Timestamp.from(Instant.parse("2026-12-01T00:00:00Z")),
                Timestamp.from(Instant.parse("2027-01-01T00:00:00Z")), "DRAFT", 1);
    }

    @Test
    void platformSearchReturnsOnlyMatchesAndReportsFilteredTotals() {
        identity(2, null);
        activity(1, null, "PLATFORM", "课程促销");
        activity(2, null, "PLATFORM", "冬季活动");
        var match = service.page("p", 1, 1, "课程");
        assertEquals(1L, match.get("total"));
        assertEquals(1L, match.get("pages"));
        assertEquals(1, ((List<?>) match.get("list")).size());
        var missing = service.page("p", 1, 10, "DF28-P-NO-MATCH-9999");
        assertEquals(0L, missing.get("total"));
        assertEquals(0L, missing.get("pages"));
        assertTrue(((List<?>) missing.get("list")).isEmpty());
    }

    @Test
    void merchantActivitySearchDoesNotCrossShopBoundary() {
        identity(1, 2001L);
        activity(1, 2001L, "SHOP", "课程活动");
        activity(2, 2002L, "SHOP", "课程活动");
        var page = service.page("m", 1, 10, "课程");
        assertEquals(1L, page.get("total"));
        assertEquals(1, ((List<?>) page.get("list")).size());
        var missing = service.page("m", 1, 10, "无匹配");
        assertEquals(0L, missing.get("total"));
        assertTrue(((List<?>) missing.get("list")).isEmpty());
    }
}
