package com.mall4j.cloud.product.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.leaf.feign.SegmentFeignClient;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.security.BusinessAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ExchangeProductSearchTest {
    private JdbcTemplate jdbc;
    private ExchangeProductService service;

    @BeforeEach
    void setUp() throws Exception {
        var dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("CREATE TABLE morrow_exchange_product(exchange_product_id BIGINT PRIMARY KEY,sku_id BIGINT,points_required BIGINT,exchange_stock INT,reserved_stock INT DEFAULT 0,sold_stock INT DEFAULT 0,per_user_limit INT,status INT,deleted INT DEFAULT 0,version INT DEFAULT 1)");
        jdbc.execute("CREATE TABLE sku(sku_id BIGINT PRIMARY KEY,spu_id BIGINT,sku_name VARCHAR(40),status INT,img_url VARCHAR(100))");
        jdbc.execute("CREATE TABLE spu(spu_id BIGINT PRIMARY KEY,shop_id BIGINT,name VARCHAR(100),main_img_url VARCHAR(100),status INT,review_status VARCHAR(16))");
        jdbc.execute("CREATE TABLE sku_stock(sku_id BIGINT PRIMARY KEY,stock INT)");
        jdbc.update("INSERT INTO sku VALUES(10,20,'一号规格',1,'/one.png'),(11,21,'二号规格',1,'/two.png')");
        jdbc.update("INSERT INTO spu VALUES(20,2001,'课程兑换商品','/one-main.png',1,'APPROVED'),(21,2002,'实体商品','/two-main.png',1,'APPROVED')");
        jdbc.update("INSERT INTO sku_stock VALUES(10,20),(11,30)");
        jdbc.update("INSERT INTO morrow_exchange_product(exchange_product_id,sku_id,points_required,exchange_stock,per_user_limit,status) VALUES(1,10,100,5,2,1),(2,11,200,8,3,1)");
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
        var access = new BusinessAccess(permissions);
        Field applicationName = BusinessAccess.class.getDeclaredField("applicationName");
        applicationName.setAccessible(true);
        applicationName.set(access, "mall4cloud_product");
        var identity = new UserInfoInTokenBO();
        identity.setUserId(90L); identity.setSysType(2); identity.setTenantId(0L); identity.setIsAdmin(0);
        AuthUserContext.set(identity);
        service = new ExchangeProductService(jdbc, new ObjectMapper(), null, access, (SegmentFeignClient) null);
    }

    @AfterEach
    void cleanIdentity() { AuthUserContext.clean(); }

    @Test
    void exchangeKeywordFiltersAcrossAllRowsBeforePaginationAndCount() {
        var matched = service.page(true, 1, 1, "课程", null);
        assertEquals(1L, matched.get("total"));
        assertEquals(1L, matched.get("pages"));
        assertEquals(1, ((List<?>) matched.get("list")).size());
        var missing = service.page(true, 1, 10, "DF28-P-NO-MATCH-9999", null);
        assertEquals(0L, missing.get("total"));
        assertEquals(0L, missing.get("pages"));
        assertTrue(((List<?>) missing.get("list")).isEmpty());
        assertEquals(2L, service.page(true, 1, 10, null, null).get("total"));
    }
}
