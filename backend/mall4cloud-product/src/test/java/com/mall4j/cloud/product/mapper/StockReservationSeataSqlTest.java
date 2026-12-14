package com.mall4j.cloud.product.mapper;

import io.seata.sqlparser.druid.DruidDelegatingSQLRecognizerFactory;
import io.seata.sqlparser.SQLType;
import io.seata.sqlparser.SQLUpdateRecognizer;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Parse the actual MyBatis statement with the production Seata recognizer. */
class StockReservationSeataSqlTest {
    @Test
    void stockReservationUsesSingleTableAtUndoExecutorInsteadOfJoinUndoImages() throws Exception {
        Configuration configuration = new Configuration();
        String resource = "mapper/SkuStockMapper.xml";
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input);
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        BoundSql bound = configuration.getMappedStatement(SkuStockMapper.class.getName() + ".reserveByOrder")
                .getBoundSql(Map.of("skuId", 801L, "count", 1));
        String sql = bound.getSql();
        SQLUpdateRecognizer recognizer = assertInstanceOf(SQLUpdateRecognizer.class,
                new DruidDelegatingSQLRecognizerFactory().create(sql, "mysql").get(0));

        assertEquals(SQLType.UPDATE, recognizer.getSQLType());
        assertEquals("sku_stock", recognizer.getTableName());
        assertFalse(recognizer.getUpdateColumns().isEmpty());
        assertEquals(6, bound.getParameterMappings().size());
    }
}
