package com.mall4j.cloud.multishop.service;

import com.mall4j.cloud.multishop.mapper.ShopUserMapper;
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

class ShopUserListTenantProjectionTest {
    private Configuration mapperConfiguration() throws Exception {
        var sourceDb = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:tenant_employee;MODE=MySQL", "sa", "");
        Configuration configuration = new Configuration(new Environment("test", new JdbcTransactionFactory(), sourceDb));
        configuration.setMapUnderscoreToCamelCase(true);
        try (InputStream source = getClass().getResourceAsStream("/mapper/ShopUserMapper.xml")) {
            assertNotNull(source);
            new XMLMapperBuilder(new InputStreamReader(source, StandardCharsets.UTF_8), configuration,
                    "mapper/ShopUserMapper.xml", configuration.getSqlFragments()).parse();
        }
        return configuration;
    }

    @Test
    void employeeListReturnsTheSameServerScopedShopIdUsedByItsPredicate() throws Exception {
        String sql = mapperConfiguration().getMappedStatement("com.mall4j.cloud.multishop.mapper.ShopUserMapper.listByShopId")
                .getBoundSql(Map.of("shopId", 9910000000001L, "nickName", "演示员工"))
                .getSql().replaceAll("\\s+", " ").toLowerCase();
        assertTrue(sql.startsWith("select shop_user_id,nick_name,`code`,phone_num,has_account,shop_id,status,version"), sql);
        assertTrue(sql.contains("where shop_id = ?"), sql);
    }

    @Test
    void sameNamedEmployeesExposeOnlyTheCurrentShopInListAndDetail() throws Exception {
        try (var session = new SqlSessionFactoryBuilder().build(mapperConfiguration()).openSession();
             var sql = session.getConnection().createStatement()) {
            sql.execute("""
                    CREATE TABLE shop_user(shop_user_id BIGINT PRIMARY KEY, shop_id BIGINT, nick_name VARCHAR(50),
                      code VARCHAR(32), phone_num VARCHAR(15), has_account INT, status INT, version INT)
                    """);
            sql.execute("""
                    INSERT INTO shop_user(shop_user_id, shop_id, nick_name, has_account, status, version) VALUES
                    (11, 9910000000001, '同名员工', 1, 1, 1), (12, 9910000000008, '同名员工', 1, 1, 1)
                    """);
            var mapper = session.getMapper(ShopUserMapper.class);
            var rows = mapper.listByShopId(9910000000001L, "同名");
            assertEquals(1, rows.size());
            assertEquals(11L, rows.get(0).getShopUserId());
            assertEquals(9910000000001L, rows.get(0).getShopId());
            assertEquals(rows.get(0).getShopId(), mapper.getByUserId(11L, 9910000000001L).getShopId());
            assertNull(mapper.getByUserId(12L, 9910000000001L));
            assertEquals(9910000000008L, mapper.listByShopId(9910000000008L, null).get(0).getShopId());
        }
    }
}
