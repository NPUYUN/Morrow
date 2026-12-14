package com.mall4j.cloud.order.controller;

import com.mall4j.cloud.order.service.MerchantOrderQueryService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkbenchOrderControllerTest {
    @Test void platformPendingCountUsesAllActiveShopsWithoutReturningPrivateOrderDetails() {
        var source = new JdbcDataSource(); source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE `order`(order_id BIGINT PRIMARY KEY,shop_id BIGINT,delete_status INT,status INT)");
        jdbc.execute("CREATE TABLE order_aftersale(status VARCHAR(32))");
        jdbc.execute("INSERT INTO `order` VALUES(1,10,0,2),(2,10,0,2),(3,11,0,2),(4,11,1,2),(5,10,0,3)");
        jdbc.execute("INSERT INTO order_aftersale VALUES('PLATFORM_PENDING'),('PLATFORM_PENDING'),('PENDING_REVIEW')");
        var orders = mock(MerchantOrderQueryService.class);
        var response = new WorkbenchOrderController(jdbc, orders).facts(0).getData();
        assertEquals(3L, response.get("pendingOrders")); assertEquals(2L, response.get("pendingAftersales"));
        assertEquals(List.of(), response.get("recentOrders"));
        assertFalse(response.get("recentOrdersUnavailableReason").toString().isBlank());
        verifyNoInteractions(orders);
    }
}
