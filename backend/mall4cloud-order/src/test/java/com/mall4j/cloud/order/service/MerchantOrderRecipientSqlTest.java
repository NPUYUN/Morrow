package com.mall4j.cloud.order.service;

import com.mall4j.cloud.api.auth.bo.UserInfoInTokenBO;
import com.mall4j.cloud.order.dto.merchant.MerchantOrderQueryRequest;
import com.mall4j.cloud.order.mapper.MerchantOrderQueryMapper;
import com.mall4j.cloud.order.mapper.OrderShippingMapper;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class MerchantOrderRecipientSqlTest {
    @Test
    void combinedRecipientFilterAndBatchLookupStayWithinVisibleShopOrders() throws Exception {
        try (var db = new SingleConnectionDataSource("jdbc:h2:mem:;MODE=MySQL", true)) {
            var jdbc = new JdbcTemplate(db);
            jdbc.execute("CREATE TABLE `order`(order_id BIGINT PRIMARY KEY, shop_id BIGINT, order_addr_id BIGINT,"
                    + "delete_status INT, create_time TIMESTAMP)");
            jdbc.execute("CREATE TABLE order_addr(order_addr_id BIGINT PRIMARY KEY, consignee VARCHAR(80), mobile VARCHAR(20))");
            jdbc.execute("CREATE TABLE order_item(order_item_id BIGINT PRIMARY KEY, order_id BIGINT, shop_id BIGINT)");
            jdbc.update("INSERT INTO order_addr VALUES (1,'林%_!甲','13800000001'),(2,'林乙','13800000001'),"
                    + "(3,'林%_!丙','13800000001'),(4,'林%_!丁','13800000001'),(5,'林%_!戊','13800000002')");
            jdbc.update("INSERT INTO `order` VALUES (101,7,1,0,NOW()),(102,7,2,0,NOW()),(103,8,3,0,NOW()),"
                    + "(104,7,4,1,NOW()),(105,7,5,2,NOW())");
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(db);
            factory.setMapperLocations(new ClassPathResource("mapper/OrderMapper.xml"),
                    new ClassPathResource("mapper/OrderItemMapper.xml"),
                    new ClassPathResource("mapper/OrderAddrMapper.xml"),
                    new ClassPathResource("mapper/MerchantOrderQueryMapper.xml"));
            var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(MerchantOrderQueryMapper.class);
            var service = new MerchantOrderQueryService(mapper, mock(OrderShippingMapper.class),
                    mock(OrderTransactionProjectionService.class));
            var identity = new UserInfoInTokenBO();
            identity.setSysType(1);
            identity.setTenantId(7L);
            identity.setUserId(91L);
            var query = new MerchantOrderQueryRequest();
            query.setRecipientName(" %_! ");
            assertEquals(2, service.search(identity, query).getTotal());
            query.setRecipientPhone("0001");
            var page = service.search(identity, query);
            assertEquals(1, page.getTotal());
            assertEquals(1, page.getList().size());
            var row = page.getList().get(0);
            assertEquals(101L, row.getOrderId());
            assertEquals("林%_!甲", row.getRecipientName());
            assertEquals("13800000001", row.getRecipientPhone());
            var addresses = mapper.selectAddressesForShop(List.of(1L, 3L, 4L), 7L);
            assertEquals(1, addresses.size());
            assertEquals(1L, addresses.get(0).getOrderAddrId());
        }
    }
}
