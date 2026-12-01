package com.mall4j.cloud.rbac.service;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.executor.keygen.Jdbc3KeyGenerator;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class UserRoleTransactionMapperTest {
    @Test void scopedDeletionUsesOnlyLockedRoleIdsAndAutoIdsAreAvailableToSeata() throws Exception {
        Configuration configuration = new Configuration();
        for (String file : List.of("UserRoleMapper", "RoleMenuMapper")) {
            try (InputStream input = getClass().getResourceAsStream("/mapper/" + file + ".xml")) {
                assertNotNull(input);
                new XMLMapperBuilder(input, configuration, file, configuration.getSqlFragments()).parse();
            }
        }
        String prefix = "com.mall4j.cloud.rbac.mapper.";
        var statement = configuration.getMappedStatement(prefix + "UserRoleMapper.deleteByUserIdAndScope");
        String deletion = statement.getBoundSql(Map.of("userId", 701L, "sysType", 1, "tenantId", 77L,
                "roleIds", List.of(90L, 91L))).getSql().replaceAll("\\s+", " ").trim().toUpperCase();
        assertTrue(deletion.startsWith("DELETE FROM USER_ROLE WHERE USER_ID=? AND ROLE_ID IN"));
        assertFalse(deletion.contains("JOIN"));
        var insertion = configuration.getMappedStatement(prefix + "UserRoleMapper.insertUserAndUserRole");
        assertInstanceOf(Jdbc3KeyGenerator.class, insertion.getKeyGenerator());
        assertFalse(insertion.getBoundSql(Map.of("userId", 701L, "roleIdList", List.of(90L))).getSql().toUpperCase().contains("IGNORE"));
        assertInstanceOf(Jdbc3KeyGenerator.class,
                configuration.getMappedStatement(prefix + "RoleMenuMapper.insertBatch").getKeyGenerator());
    }
}
