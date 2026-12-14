package com.mall4j.cloud.order.service;

import com.mall4j.cloud.order.mapper.OrderMapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.Reader;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderPaymentTransitionSqlTest {
    @Test
    void duplicatePaymentSqlCannotReopenClosedOrRegressFulfilledOrders() throws Exception {
        String sql = mappedSql("updateByToPaySuccess");
        String where = sql.substring(sql.indexOf("where"));
        assertTrue(where.matches(".*`status`\\s*=\\s*1.*"), where);
        assertTrue(where.matches(".*is_payed\\s*=\\s*0.*"), where);
    }

    @Test
    void freeOrderTransitionAlsoRequiresZeroAmount() throws Exception {
        String sql = mappedSql("completeZeroAmountOrders");
        String where = sql.substring(sql.indexOf("where"));
        assertTrue(where.matches(".*`status`\\s*=\\s*1.*"), where);
        assertTrue(where.matches(".*is_payed\\s*=\\s*0.*"), where);
        assertTrue(where.matches(".*total\\s*=\\s*0.*"), where);
    }

    private String mappedSql(String method) throws Exception {
        Configuration config = new Configuration();
        String resource = "mapper/OrderMapper.xml";
        try (Reader reader = Resources.getResourceAsReader(resource)) {
            new XMLMapperBuilder(reader, config, resource, config.getSqlFragments()).parse();
        }
        return config.getMappedStatement(OrderMapper.class.getName() + "." + method)
                .getBoundSql(Map.of("orderIds", List.of(101L, 202L))).getSql()
                .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
