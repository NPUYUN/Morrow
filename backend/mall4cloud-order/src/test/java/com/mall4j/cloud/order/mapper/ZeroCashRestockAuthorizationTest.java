package com.mall4j.cloud.order.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ZeroCashRestockAuthorizationTest {
    @Test void zeroSettlementRequiresCompleteCanonicalProofAndCashStillNeedsProviderSuccess() throws Exception {
        var db=new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";MODE=MySQL;DATABASE_TO_LOWER=TRUE","sa",""));
        db.execute("SET DB_CLOSE_DELAY -1");
        for(String ddl:new String[]{
            "CREATE TABLE order_aftersale_restock_outbox(business_id VARCHAR(100),aftersale_id BIGINT,order_item_id BIGINT,shop_id BIGINT,sku_id BIGINT,quantity INT)",
            "CREATE TABLE order_aftersale(aftersale_id BIGINT,order_id BIGINT,user_id BIGINT,shop_id BIGINT,status VARCHAR(20),refund_authorization_id VARCHAR(100),refund_id VARCHAR(100),refund_goods_fee BIGINT,refund_freight_fee BIGINT)",
            "CREATE TABLE order_item_refund_ledger(aftersale_id BIGINT,order_item_id BIGINT,status VARCHAR(20),quantity INT)",
            "CREATE TABLE order_item(order_item_id BIGINT,order_id BIGINT,sku_id BIGINT)",
            "CREATE TABLE order_aftersale_refund_result_event(authorization_id VARCHAR(100),refund_id VARCHAR(100),status VARCHAR(20))",
            "CREATE TABLE order_aftersale_refund_authorization(authorization_id VARCHAR(100),aftersale_id BIGINT,order_id BIGINT,user_id BIGINT,shop_id BIGINT,payment_group_id VARCHAR(100),payment_attempt_id VARCHAR(100),amount_fee BIGINT,refund_goods_fee BIGINT,refund_freight_fee BIGINT,currency VARCHAR(3))",
            "CREATE TABLE checkout_payment_group(payment_group_id VARCHAR(100),user_id BIGINT,status VARCHAR(20),settlement_attempt_id VARCHAR(100))",
            "CREATE TABLE order_aftersale_event(aftersale_id BIGINT,code VARCHAR(40),actor_type VARCHAR(20))"
        }) db.execute(ddl);
        db.update("INSERT INTO order_aftersale_restock_outbox VALUES('restock-1',1,11,10,22,2)");
        db.update("INSERT INTO order_aftersale VALUES(1,2,3,10,'COMPLETED','auth','zero-auth',0,0)");
        db.update("INSERT INTO order_item_refund_ledger VALUES(1,11,'SUCCEEDED',2)");
        db.update("INSERT INTO order_item VALUES(11,2,22)");
        db.update("INSERT INTO order_aftersale_refund_authorization VALUES('auth',1,2,3,10,'group','attempt',0,0,0,'CNY')");
        db.update("INSERT INTO checkout_payment_group VALUES('group',3,'PAID','attempt')");
        var config=new Configuration();
        try(var input=new ClassPathResource("mapper/AftersaleMapper.xml").getInputStream()) {
            new XMLMapperBuilder(input,config,"mapper/AftersaleMapper.xml",config.getSqlFragments()).parse();
        }
        String sql=config.getMappedStatement(AftersaleMapper.class.getName()+".getApprovedRestock").getBoundSql(Map.of("businessId","restock-1")).getSql();
        assertTrue(db.queryForList(sql,"restock-1").isEmpty(),"no internal settlement event yet");
        db.update("INSERT INTO order_aftersale_event VALUES(1,'ZERO_RIGHTS_SETTLED','SYSTEM')");
        assertEquals(1,db.queryForList(sql,"restock-1").size());
        db.update("UPDATE checkout_payment_group SET settlement_attempt_id='other'");
        assertTrue(db.queryForList(sql,"restock-1").isEmpty());
        db.update("UPDATE checkout_payment_group SET settlement_attempt_id='attempt'");
        db.update("UPDATE order_aftersale_refund_authorization SET amount_fee=1");
        assertTrue(db.queryForList(sql,"restock-1").isEmpty());
        db.update("UPDATE order_aftersale SET refund_goods_fee=100,refund_id='cash-refund'");
        db.update("INSERT INTO order_aftersale_refund_result_event VALUES('auth','cash-refund','UNKNOWN')");
        assertTrue(db.queryForList(sql,"restock-1").isEmpty());
        db.update("UPDATE order_aftersale_refund_result_event SET status='SUCCEEDED'");
        assertEquals(1,db.queryForList(sql,"restock-1").size());
        db.update("UPDATE order_item_refund_ledger SET quantity=1");
        assertTrue(db.queryForList(sql,"restock-1").isEmpty(),"never restock above successful quantity");
    }
}
