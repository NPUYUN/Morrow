package com.mall4j.cloud.multishop.service;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ShopUserListTenantProjectionTest {
    @Test
    void employeeListReturnsTheSameServerScopedShopIdUsedByItsPredicate() throws Exception {
        Configuration configuration = new Configuration();
        try (InputStream source = getClass().getResourceAsStream("/mapper/ShopUserMapper.xml")) {
            assertNotNull(source);
            new XMLMapperBuilder(new InputStreamReader(source, StandardCharsets.UTF_8), configuration,
                    "mapper/ShopUserMapper.xml", configuration.getSqlFragments()).parse();
        }
        String sql = configuration.getMappedStatement("com.mall4j.cloud.multishop.mapper.ShopUserMapper.listByShopId")
                .getBoundSql(Map.of("shopId", 9910000000001L, "nickName", "演示员工"))
                .getSql().replaceAll("\\s+", " ").toLowerCase();
        assertTrue(sql.startsWith("select shop_user_id,nick_name,`code`,phone_num,has_account,shop_id,status,version"), sql);
        assertTrue(sql.contains("where shop_id = ?"), sql);
    }
}
