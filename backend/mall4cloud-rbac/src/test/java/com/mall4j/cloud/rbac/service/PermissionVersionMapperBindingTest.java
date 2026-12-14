package com.mall4j.cloud.rbac.service;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class PermissionVersionMapperBindingTest {
    @Test void singleAndBatchVersionsShareScalarTenantScopeBinding() throws Exception {
        Configuration configuration = new Configuration();
        try (InputStream input = getClass().getResourceAsStream("/mapper/PermissionVersionMapper.xml")) {
            assertNotNull(input);
            new XMLMapperBuilder(input, configuration, "mapper/PermissionVersionMapper.xml", configuration.getSqlFragments()).parse();
        }
        for (Long tenant : new Long[]{77L, null}) {
            Map<String, Object> parameters = new HashMap<>();
            parameters.put("sysType", tenant == null ? 2 : 1); parameters.put("tenantId", tenant);
            parameters.put("userId", 88L); parameters.put("userIds", List.of(88L, 89L));
            for (String method : List.of("get", "increment", "incrementForUsers")) {
                BoundSql bound = configuration.getMappedStatement("com.mall4j.cloud.rbac.mapper.PermissionVersionMapper." + method).getBoundSql(parameters);
                assertEquals(tenant == null ? 0L : tenant, bound.getAdditionalParameter("tenantScope"));
                assertFalse(bound.getSql().toUpperCase().contains("COALESCE"));
                assertTrue(bound.getParameterMappings().stream().anyMatch(mapping -> mapping.getProperty().equals("tenantScope")));
            }
        }
    }
}
