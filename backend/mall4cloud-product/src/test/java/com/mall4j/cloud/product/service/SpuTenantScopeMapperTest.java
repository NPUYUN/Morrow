package com.mall4j.cloud.product.service;

import com.mall4j.cloud.product.dto.SpuPageSearchDTO;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SpuTenantScopeMapperTest {
    @Test
    void merchantTenantIsAppliedByTheActualPagedProductMapperStatement() throws Exception {
        Configuration configuration = new Configuration();
        try (InputStream source = getClass().getResourceAsStream("/mapper/SpuMapper.xml")) {
            assertNotNull(source);
            new XMLMapperBuilder(new InputStreamReader(source, StandardCharsets.UTF_8), configuration,
                    "mapper/SpuMapper.xml", configuration.getSqlFragments()).parse();
        }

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
}
