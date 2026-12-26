package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.api.rbac.feign.PermissionFeignClient;
import com.mall4j.cloud.api.rbac.dto.ClearUserPermissionsCacheDTO;
import com.mall4j.cloud.common.response.ServerResponseEntity;
import com.mall4j.cloud.common.security.AuthUserContext;
import com.mall4j.cloud.common.security.BusinessAccess;
import com.mall4j.cloud.order.dto.merchant.MerchantMessageReadInput;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MerchantMessageServiceTest {
    private JdbcTemplate jdbc;
    private UserInfoInTokenBO identity;
    private MerchantMessageService service;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:merchant-message-service-test;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("DROP ALL OBJECTS");
        jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.order.service.MerchantMessageTestSqlFunctions.utcTimestamp'");
        jdbc.execute("CREATE TABLE order_merchant_message (message_id BIGINT PRIMARY KEY,scope VARCHAR(16),shop_id BIGINT,visibility_status VARCHAR(24),event_code VARCHAR(48),title VARCHAR(120),content VARCHAR(500),target_type VARCHAR(16),target_id BIGINT,created_at TIMESTAMP)");
        jdbc.execute("CREATE TABLE order_merchant_message_read (message_id BIGINT,user_id BIGINT,read_at TIMESTAMP,PRIMARY KEY(message_id,user_id))");
        jdbc.update("INSERT INTO order_merchant_message VALUES(1,'ORDER',77,'VISIBLE','PAID_CANCELLED','停止发货','订单已取消','ORDER',901,TIMESTAMP '2026-12-21 03:00:00')");
        jdbc.update("INSERT INTO order_merchant_message VALUES(2,'ORDER',88,'VISIBLE','PAID_CANCELLED','异店消息','不应可见','ORDER',902,TIMESTAMP '2026-12-21 03:00:00')");
        jdbc.update("INSERT INTO order_merchant_message VALUES(3,'AFTERSALE',77,'VISIBLE','APPLICATION_SUBMITTED','新售后','待处理','AFTERSALE',903,TIMESTAMP '2026-12-21 03:00:00')");

        PermissionFeignClient permissions = new PermissionFeignClient() {
            @Override
            public ServerResponseEntity<Boolean> checkPermission(Long userId, Integer sysType, String uri,
                                                                  Integer isAdmin, Long tenantId, Integer method) {
                return ServerResponseEntity.success(uri.equals("/m/order/page") && method == 1);
            }

            @Override
            public ServerResponseEntity<Void> clearUserPermissionsCache(ClearUserPermissionsCacheDTO request) {
                return ServerResponseEntity.success(null);
            }
        };
        service = new MerchantMessageService(jdbc, new BusinessAccess(permissions));
        identity = new UserInfoInTokenBO();
        identity.setUserId(10L); identity.setSysType(1); identity.setTenantId(77L); identity.setIsAdmin(0);
        AuthUserContext.set(identity);
    }

    @AfterEach
    void clearContext() { AuthUserContext.clean(); }

    @Test
    @Timeout(20)
    void pageAndReadRemainWithinShopAndGrantedOrderScope() {
        var result = service.page(identity, null, 1, 20, false);
        assertEquals(1, result.total());
        assertEquals("901", result.list().get(0).targetId());

        assertThrows(RuntimeException.class, () -> service.page(identity, "AFTERSALE", 1, 20, false));

        MerchantMessageReadInput read = new MerchantMessageReadInput();
        read.setScope("ORDER"); read.setAll(true);
        assertEquals(1, service.markRead(identity, read));
        assertEquals(0L, service.unreadCount(identity).orders());
        assertNull(service.unreadCount(identity).aftersales());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM order_merchant_message_read WHERE message_id=2", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM order_merchant_message_read WHERE message_id=3", Integer.class));
    }
}
