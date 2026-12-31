package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.mapper.AftersaleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the actual conditional MyBatis update on H2; not an InnoDB or Seata simulation. */
class ReturnedOrderClosureSqlTest {
    private JdbcTemplate jdbc;
    private AftersaleMapper mapper;

    @BeforeEach void database() throws Exception {
        var source=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1","sa","");
        jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE ALIAS UTC_TIMESTAMP FOR 'com.mall4j.cloud.order.service.MerchantMessageTestSqlFunctions.utcTimestamp'");
        jdbc.execute("CREATE TABLE `order`(order_id BIGINT PRIMARY KEY,user_id BIGINT,shop_id BIGINT,status INT,is_payed INT,version BIGINT,cancel_time TIMESTAMP,update_time TIMESTAMP)");
        jdbc.execute("CREATE TABLE order_shipment(order_id BIGINT PRIMARY KEY,shop_id BIGINT)");
        jdbc.execute("CREATE TABLE order_item(order_item_id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,shop_id BIGINT,sku_id BIGINT,count INT)");
        jdbc.execute("CREATE TABLE effective_order_item_settlement_snapshot(order_item_id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,shop_id BIGINT,paid_goods_fee BIGINT,source VARCHAR(50))");
        jdbc.execute("CREATE TABLE order_item_refund_ledger(aftersale_id BIGINT,order_id BIGINT,order_item_id BIGINT,user_id BIGINT,quantity INT,refund_goods_fee BIGINT,status VARCHAR(20),PRIMARY KEY(aftersale_id,order_item_id))");
        jdbc.execute("CREATE TABLE order_aftersale(aftersale_id BIGINT PRIMARY KEY,order_id BIGINT,user_id BIGINT,shop_id BIGINT,status VARCHAR(20),type VARCHAR(20),refund_authorization_id VARCHAR(36),refund_id VARCHAR(64),refund_goods_fee BIGINT,refund_freight_fee BIGINT)");
        jdbc.execute("CREATE TABLE order_aftersale_item(aftersale_id BIGINT,order_id BIGINT,order_item_id BIGINT,user_id BIGINT,quantity INT,refund_goods_fee BIGINT,PRIMARY KEY(aftersale_id,order_item_id))");
        jdbc.execute("CREATE TABLE order_aftersale_return(aftersale_id BIGINT PRIMARY KEY,inspection_received BOOLEAN,inspection_resellable BOOLEAN,submitted_at TIMESTAMP,inspected_at TIMESTAMP,inspection_json VARCHAR(3000))");
        jdbc.execute("CREATE TABLE order_aftersale_refund_authorization(authorization_id VARCHAR(36) PRIMARY KEY,aftersale_id BIGINT,order_id BIGINT,user_id BIGINT,shop_id BIGINT,amount_fee BIGINT,refund_goods_fee BIGINT,refund_freight_fee BIGINT,currency VARCHAR(3))");
        jdbc.execute("CREATE TABLE order_aftersale_refund_result_event(event_id VARCHAR(128) PRIMARY KEY,authorization_id VARCHAR(36),refund_id VARCHAR(64),status VARCHAR(20),amount_fee BIGINT,currency VARCHAR(3))");
        jdbc.execute("CREATE TABLE order_aftersale_restock_outbox(business_id VARCHAR(100) PRIMARY KEY,aftersale_id BIGINT,order_item_id BIGINT,shop_id BIGINT,sku_id BIGINT,quantity INT,status VARCHAR(20))");
        jdbc.update("INSERT INTO `order`(order_id,user_id,shop_id,status,is_payed,version) VALUES(500,7,200,3,1,9)");
        jdbc.update("INSERT INTO order_shipment VALUES(500,200)");
        item(701,1,1000);
        completedReturn(900,701,1,1000);
        var factory=new SqlSessionFactoryBean();factory.setDataSource(source);
        factory.setMapperLocations(new ClassPathResource("mapper/AftersaleMapper.xml"));
        mapper=new SqlSessionTemplate(factory.getObject()).getMapper(AftersaleMapper.class);
    }

    @Test void fullReceivedPaidReturnClosesOnceWithoutWaitingForAsynchronousRestock() {
        assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM order_aftersale_restock_outbox",String.class));
        assertEquals(1,close());
        assertEquals(6,jdbc.queryForObject("SELECT status FROM `order`",Integer.class));
        assertEquals(10L,jdbc.queryForObject("SELECT version FROM `order`",Long.class));
        assertNotNull(jdbc.queryForObject("SELECT cancel_time FROM `order`",java.sql.Timestamp.class));
        assertEquals(0,close());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM order_aftersale_restock_outbox",Integer.class));
    }

    @Test void accumulatedPartialReturnsCloseOnlyAfterTheEntireQuantityAndPaidGoodsAreReturned() {
        jdbc.update("UPDATE order_item SET count=2");
        jdbc.update("UPDATE effective_order_item_settlement_snapshot SET paid_goods_fee=2001");
        assertEquals(0,close());
        completedReturn(901,701,1,1001);
        assertEquals(1,close());
    }

    @Test void everyOrderLineMustBeCompletelyReturned() {
        item(702,1,500);
        assertEquals(0,close());
        completedReturn(901,702,1,500);
        assertEquals(1,close());
    }

    @Test void receivedButNonResellableGoodsStillHaveATerminalRefundedOrder() {
        jdbc.update("UPDATE order_aftersale_return SET inspection_resellable=FALSE");
        jdbc.update("DELETE FROM order_aftersale_restock_outbox");
        assertEquals(1,close());
    }

    @Test void returningTwoWithOnlyOneResellableClosesWithOnlyOneStockCredit() {
        jdbc.update("UPDATE order_item SET count=2");
        jdbc.update("UPDATE effective_order_item_settlement_snapshot SET paid_goods_fee=2000");
        jdbc.update("UPDATE order_item_refund_ledger SET quantity=2,refund_goods_fee=2000");
        jdbc.update("UPDATE order_aftersale_item SET quantity=2,refund_goods_fee=2000");
        jdbc.update("UPDATE order_aftersale SET refund_goods_fee=2000");
        jdbc.update("UPDATE order_aftersale_refund_authorization SET amount_fee=2000,refund_goods_fee=2000");
        jdbc.update("UPDATE order_aftersale_refund_result_event SET amount_fee=2000");
        jdbc.update("UPDATE order_aftersale_return SET inspection_resellable=FALSE,inspection_json=?",
                "{\"receivedQuantities\":[{\"orderItemId\":\"701\",\"quantity\":2,\"resellableQuantity\":1}]}");
        assertEquals(1,jdbc.queryForObject("SELECT quantity FROM order_aftersale_restock_outbox",Integer.class));
        assertEquals(1,close());
        assertEquals(1,jdbc.queryForObject("SELECT quantity FROM order_aftersale_restock_outbox",Integer.class));
    }

    @Test void alreadyReceivedOrderCanCloseAfterItsFullReturnWithoutErasingOriginalReceiptHistory() {
        jdbc.update("UPDATE `order` SET status=5");
        assertEquals(1,close());
    }

    @ParameterizedTest
    @MethodSource("unprovenFacts")
    void incompleteForeignOrFailedFactsNeverCloseTheOrder(String mutation) {
        jdbc.update(mutation);
        assertEquals(0,close(),mutation);
        assertNotEquals(6,jdbc.queryForObject("SELECT status FROM `order` WHERE order_id=500",Integer.class));
    }

    static Stream<String> unprovenFacts() {
        return Stream.of(
            "UPDATE `order` SET user_id=8",
            "UPDATE `order` SET shop_id=201",
            "UPDATE `order` SET version=10",
            "UPDATE `order` SET is_payed=0",
            "DELETE FROM order_shipment",
            "UPDATE order_shipment SET shop_id=201",
            "UPDATE order_item SET count=2",
            "UPDATE order_item SET shop_id=201",
            "UPDATE effective_order_item_settlement_snapshot SET paid_goods_fee=1001",
            "UPDATE effective_order_item_settlement_snapshot SET source='UNVERIFIED'",
            "UPDATE order_item_refund_ledger SET user_id=8",
            "UPDATE order_item_refund_ledger SET order_id=501",
            "UPDATE order_item_refund_ledger SET status='UNKNOWN'",
            "UPDATE order_item_refund_ledger SET status='FAILED'",
            "UPDATE order_aftersale SET type='REFUND_ONLY'",
            "UPDATE order_aftersale SET status='REFUNDING'",
            "UPDATE order_aftersale SET shop_id=201",
            "UPDATE order_aftersale_item SET quantity=2",
            "UPDATE order_aftersale_item SET user_id=8",
            "UPDATE order_aftersale_return SET inspection_received=FALSE",
            "UPDATE order_aftersale_return SET inspected_at=NULL",
            "UPDATE order_aftersale_refund_authorization SET user_id=8",
            "UPDATE order_aftersale_refund_authorization SET order_id=501",
            "UPDATE order_aftersale_refund_result_event SET status='PROCESSING'",
            "UPDATE order_aftersale_refund_result_event SET status='FAILED'",
            "UPDATE order_aftersale_refund_result_event SET amount_fee=999",
            "UPDATE order_aftersale_restock_outbox SET sku_id=999",
            "DELETE FROM order_aftersale_restock_outbox"
        );
    }

    private int close() { return mapper.closeFullyReturnedPaidOrder(500L,7L,200L,9L); }

    private void item(long id,int quantity,long paidGoods) {
        jdbc.update("INSERT INTO order_item VALUES(?,500,7,200,?,?)",id,id+8000,quantity);
        jdbc.update("INSERT INTO effective_order_item_settlement_snapshot VALUES(?,500,7,200,?,'SERVER_CHECKOUT_SNAPSHOT')",id,paidGoods);
    }

    private void completedReturn(long after,long item,int quantity,long goods) {
        String auth="auth-"+after,refund="refund-"+after;
        jdbc.update("INSERT INTO order_aftersale VALUES(?,500,7,200,'COMPLETED','RETURN_REFUND',?,?,?,0)",after,auth,refund,goods);
        jdbc.update("INSERT INTO order_aftersale_item VALUES(?,500,?,7,?,?)",after,item,quantity,goods);
        jdbc.update("INSERT INTO order_item_refund_ledger VALUES(?,500,?,7,?,?,'SUCCEEDED')",after,item,quantity,goods);
        jdbc.update("INSERT INTO order_aftersale_return VALUES(?,TRUE,TRUE,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'{}')",after);
        jdbc.update("INSERT INTO order_aftersale_refund_authorization VALUES(?,?,500,7,200,?,?,0,'CNY')",auth,after,goods,goods);
        jdbc.update("INSERT INTO order_aftersale_refund_result_event VALUES(?,?,?,'SUCCEEDED',?,'CNY')","event-"+after,auth,refund,goods);
        jdbc.update("INSERT INTO order_aftersale_restock_outbox VALUES(?,?,?,200,?,?,'PENDING')","stock-"+after,after,item,item+8000,quantity);
    }
}
