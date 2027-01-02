package com.mall4j.cloud.product.service;

import com.mall4j.cloud.product.dto.SpuPageSearchDTO;
import com.mall4j.cloud.product.mapper.SpuMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SpuTenantScopeMapperTest {
    private Configuration mapperConfiguration() throws Exception {
        var sourceDb = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:tenant_spu;MODE=MySQL", "sa", "");
        Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), sourceDb));
        configuration.setMapUnderscoreToCamelCase(true);
        try (InputStream source = getClass().getResourceAsStream("/mapper/SpuMapper.xml")) {
            assertNotNull(source);
            new XMLMapperBuilder(new InputStreamReader(source, StandardCharsets.UTF_8), configuration,
                    "mapper/SpuMapper.xml", configuration.getSqlFragments()).parse();
        }

        return configuration;
    }

    @Test
    void merchantTenantIsAppliedByTheActualPagedProductMapperStatement() throws Exception {
        Configuration configuration = mapperConfiguration();
        SpuPageSearchDTO merchantQuery = new SpuPageSearchDTO();
        merchantQuery.setShopId(9910000000001L);
        String scopedSql = configuration.getMappedStatement("com.mall4j.cloud.product.mapper.SpuMapper.list")
                .getBoundSql(Map.of("spu", merchantQuery)).getSql().replaceAll("\\s+", " ").toLowerCase();
        assertTrue(scopedSql.contains("and s.shop_id = ?"), scopedSql);

        merchantQuery.setShopId(null);
        String platformSql = configuration.getMappedStatement("com.mall4j.cloud.product.mapper.SpuMapper.list")
                .getBoundSql(Map.of("spu", merchantQuery)).getSql().replaceAll("\\s+", " ").toLowerCase();
        assertFalse(platformSql.contains("and s.shop_id = ?"), platformSql);
    }

    @Test
    void sameNamedProductsAreIsolatedBeforeMappingTheShopId() throws Exception {
        try (var session = new SqlSessionFactoryBuilder().build(mapperConfiguration()).openSession();
             var sql = session.getConnection().createStatement()) {
            sql.execute("""
                    CREATE TABLE spu(spu_id BIGINT PRIMARY KEY, shop_id BIGINT, name VARCHAR(80), status INT,
                      create_time TIMESTAMP, update_time TIMESTAMP, brand_id BIGINT, shop_category_id BIGINT,
                      category_id BIGINT, selling_point VARCHAR(80), img_urls VARCHAR(80), main_img_url VARCHAR(80),
                      price_fee BIGINT, market_price_fee BIGINT, review_status VARCHAR(30), review_reason VARCHAR(80),
                      version INT, main_img_file_id BIGINT, image_file_ids VARCHAR(80), supports_seven_day INT,
                      has_sku_img INT, seq INT, origin_place VARCHAR(80), launch_date DATE)
                    """);
            sql.execute("CREATE TABLE spu_extension(spu_id BIGINT, actual_stock INT, sale_num INT)");
            sql.execute("""
                    INSERT INTO spu(spu_id, shop_id, name, status) VALUES
                    (1, 9910000000001, '同名商品', 1), (2, 9910000000008, '同名商品', 1),
                    (3, 9910000000001, '同名商品', -1)
                    """);
            var mapper = session.getMapper(SpuMapper.class);
            var query = new SpuPageSearchDTO();
            query.setKeyword("同名");
            query.setShopId(9910000000001L);
            var rows = mapper.list(query);
            assertEquals(1, rows.size());
            assertEquals(1L, rows.get(0).getSpuId());
            assertEquals(9910000000001L, rows.get(0).getShopId());
            query.setSpuId(2L);
            assertTrue(mapper.list(query).isEmpty());
            query.setShopId(9910000000008L);
            assertEquals(9910000000008L, mapper.list(query).get(0).getShopId());
        }
    }
}
