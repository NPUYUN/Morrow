package com.mall4j.cloud.product.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConsumerReviewMapperSqlContractTest {
    @Test
    void publicRowsAndCountBothFilterApprovedWithoutJoiningImagesIntoPagination() throws Exception {
        Configuration configuration = new Configuration();
        String resource = "mapper/ConsumerReviewMapper.xml";
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input);
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        Map<String, Object> parameters = Map.of("spuId", 2001L, "sort", "LATEST", "hasImages", true,
                "limit", 10, "offset", 0L);
        BoundSql rows = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".listPublic")
                .getBoundSql(parameters);
        BoundSql count = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".countPublic")
                .getBoundSql(parameters);

        assertTrue(rows.getSql().contains("r.status='APPROVED'"));
        assertTrue(count.getSql().contains("r.status='APPROVED'"));
        assertTrue(rows.getSql().contains("exists(select 1 from consumer_review_image"));
        assertFalse(rows.getSql().contains("join consumer_review_image"));
        assertTrue(count.getSql().contains("exists(select 1 from consumer_review_image"));
        assertTrue(rows.getSql().contains("order by r.created_at desc,r.review_id desc"));

        String claim = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".insertOperation")
                .getBoundSql(Map.of("userId", 51L, "operation", "MAIN", "key", "review-operation-key-0001", "requestHash", "a".repeat(64)))
                .getSql().toLowerCase(java.util.Locale.ROOT);
        assertFalse(claim.contains("insert ignore"), "Seata must not record an ignored existing key as an inserted undo image");
        String append = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".append")
                .getBoundSql(Map.of("reviewId", 1L, "userId", 51L, "expectedVersion", 1,
                        "content", "new append", "appendCreatedAt", java.time.LocalDateTime.now())).getSql();
        assertTrue(append.contains("status='PENDING'"), "new appended content must be reviewed before becoming public");
    }

    @Test
    void schemaHasOneMainReviewPerOrderItemAndDedicatedTransactionalIdempotencyKey() throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of("").toAbsolutePath();
        while (root != null && !java.nio.file.Files.exists(root.resolve("database/migrations/20261130_consumer_review_tables.sql"))) {
            root = root.getParent();
        }
        assertNotNull(root, "repository root with the consumer-review migration");
        String migration = java.nio.file.Files.readString(root.resolve("database/migrations/20261130_consumer_review_tables.sql"));
        assertTrue(migration.contains("UNIQUE KEY uk_consumer_review_order_item (order_item_id)"));
        assertTrue(migration.contains("PRIMARY KEY (user_id, operation, idempotency_key)"));
    }
}
