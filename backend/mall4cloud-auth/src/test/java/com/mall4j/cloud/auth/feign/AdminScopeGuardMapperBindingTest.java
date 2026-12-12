package com.mall4j.cloud.auth.feign;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class AdminScopeGuardMapperBindingTest {
    @Test void guardPrimaryKeysAreBoundScalarsForMerchantAndPlatform() throws Exception {
        Configuration configuration = new Configuration();
        try (InputStream input = getClass().getResourceAsStream("/mapper/AdminScopeGuardMapper.xml")) {
            assertNotNull(input);
            new XMLMapperBuilder(input, configuration, "mapper/AdminScopeGuardMapper.xml", configuration.getSqlFragments()).parse();
        }
        for (Long tenant : new Long[]{77L, null}) {
            Map<String, Object> parameters = new HashMap<>();
            parameters.put("sysType", tenant == null ? 2 : 1); parameters.put("tenantId", tenant);
            BoundSql bound = configuration.getMappedStatement("com.mall4j.cloud.auth.mapper.AdminScopeGuardMapper.touch").getBoundSql(parameters);
            assertEquals(tenant == null ? 0L : tenant, bound.getAdditionalParameter("tenantScope"));
            assertFalse(bound.getSql().toUpperCase().contains("COALESCE"));
            assertTrue(bound.getSql().replaceAll("\\s+", "").contains("VALUES(?,?,1)"));
        }
    }
}
