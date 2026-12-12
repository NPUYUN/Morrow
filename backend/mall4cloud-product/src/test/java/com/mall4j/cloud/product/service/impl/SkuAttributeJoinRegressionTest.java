package com.mall4j.cloud.product.service.impl;

import com.mall4j.cloud.product.mapper.SkuMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.*;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Real LEFT JOIN mapping: an SKU without sale attributes must not acquire a null:null specification. */
class SkuAttributeJoinRegressionTest {
    private SqlSession session;
    private JdbcTemplate jdbc;
    @BeforeEach void setup() throws Exception {
        JdbcDataSource source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE sku(sku_id BIGINT,create_time TIMESTAMP,update_time TIMESTAMP,sku_name VARCHAR(100),spu_id BIGINT,attrs VARCHAR(100),img_url VARCHAR(200),img_file_id BIGINT,price_fee BIGINT,market_price_fee BIGINT,status INT,weight DECIMAL,volume DECIMAL,party_code VARCHAR(50),model_id BIGINT)");
        jdbc.execute("CREATE TABLE sku_stock(sku_id BIGINT,stock INT)");
        jdbc.execute("CREATE TABLE spu_sku_attr_value(spu_sku_attr_id BIGINT,sku_id BIGINT,attr_id BIGINT,attr_name VARCHAR(50),attr_value_id BIGINT,attr_value_name VARCHAR(50),status INT)");
        jdbc.update("INSERT INTO sku(sku_id,spu_id,sku_name,status,price_fee) VALUES(1,10,'标准规格',1,1000)");
        jdbc.update("INSERT INTO sku_stock VALUES(1,7)");
        Configuration config = new Configuration(new Environment("join-regression", new JdbcTransactionFactory(), source));
        try (var xml = getClass().getResourceAsStream("/mapper/SkuMapper.xml")) {
            assertNotNull(xml); new XMLMapperBuilder(xml, config, "mapper/SkuMapper.xml", config.getSqlFragments()).parse();
        }
        session = new SqlSessionFactoryBuilder().build(config).openSession();
    }
    @AfterEach void cleanup() { if (session != null) session.close(); }
    @Test void noAttributeRowProducesAnEmptyCollectionForBothQueries() {
        var mapper=session.getMapper(SkuMapper.class);
        var item=mapper.listBySpuId(10L).get(0);
        assertEquals(7,item.getStock()); assertTrue(item.getSpuSkuAttrValues().isEmpty());
        assertTrue(mapper.listBySpuIdAndExtendInfo(10L).get(0).getSpuSkuAttrValues().isEmpty());
    }
    @Test void realAttributeRowsRemainPresentWhileDisabledRowsStayExcluded() {
        jdbc.update("INSERT INTO spu_sku_attr_value VALUES(101,1,201,'颜色',301,'红色',1),(102,1,202,'旧规格',302,'旧值',0)");
        var attrs=session.getMapper(SkuMapper.class).listBySpuId(10L).get(0).getSpuSkuAttrValues();
        assertEquals(1,attrs.size()); assertEquals("颜色",attrs.get(0).getAttrName()); assertEquals("红色",attrs.get(0).getAttrValueName());
    }
}
