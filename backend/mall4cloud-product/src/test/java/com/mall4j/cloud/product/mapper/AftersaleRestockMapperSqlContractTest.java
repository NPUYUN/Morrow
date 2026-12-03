package com.mall4j.cloud.product.mapper;

import com.mall4j.cloud.product.model.AftersaleRestockClaim;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AftersaleRestockMapperSqlContractTest {
    @Test
    void claimUsesOneLockedBusinessKeyAndNeverAnIgnoredSeataInsert() throws Exception {
        Configuration configuration = new Configuration();
        String resource = "mapper/AftersaleRestockMapper.xml";
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input);
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        AftersaleRestockClaim claim = new AftersaleRestockClaim();
        claim.setBusinessId("aftersale:900:restock:701"); claim.setShopId(200L);
        claim.setSkuId(7010L); claim.setQuantity(2);
        String prefix = AftersaleRestockMapper.class.getName() + ".";
        String insert = configuration.getMappedStatement(prefix + "insertClaim")
                .getBoundSql(Map.of("claim", claim)).getSql().toLowerCase(Locale.ROOT);
        assertTrue(insert.contains("insert into inventory_aftersale_restock_claim"));
        assertFalse(insert.contains("insert ignore"));
        assertFalse(insert.contains("on duplicate key"));
        String lock = configuration.getMappedStatement(prefix + "lockClaim")
                .getBoundSql(Map.of("businessId", claim.getBusinessId())).getSql().toLowerCase(Locale.ROOT);
        assertTrue(lock.contains("where business_id=? for update"));
        String complete = configuration.getMappedStatement(prefix + "completeClaim")
                .getBoundSql(Map.of("businessId", claim.getBusinessId())).getSql().toLowerCase(Locale.ROOT);
        assertTrue(complete.contains("where business_id=? and status='processing'"));
    }
}
