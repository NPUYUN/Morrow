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

        assertTrue(rows.getSql().contains("r.status='APPROVED' and r.deleted_at is null"));
        assertTrue(count.getSql().contains("r.status='APPROVED' and r.deleted_at is null"));
        assertTrue(rows.getSql().contains("exists(select 1 from consumer_review_image"));
        assertFalse(rows.getSql().contains("join consumer_review_image"));
        assertTrue(count.getSql().contains("exists(select 1 from consumer_review_image"));
        assertTrue(rows.getSql().contains("order by r.created_at desc,r.review_id desc"));
        Map<String, Object> sortedParameters = Map.of("spuId", 2001L, "sort", "RATING_DESC", "hasImages", false,
                "limit", 10, "offset", 0L);
        BoundSql sorted = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".listPublic")
                .getBoundSql(sortedParameters);
        BoundSql sortedCount = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".countPublic")
                .getBoundSql(sortedParameters);
        assertTrue(sorted.getSql().contains("order by r.rating desc,r.created_at desc,r.review_id desc"));
        assertTrue(sortedCount.getSql().contains("not exists(select 1 from consumer_review_image"));
        assertTrue(sortedCount.getSql().contains("r.status='APPROVED' and r.deleted_at is null"));
        Map.of("POSITIVE", "r.rating >= 4", "NEUTRAL", "r.rating = 3", "NEGATIVE", "r.rating <= 2")
                .forEach((ratingGroup, predicate) -> {
                    Map<String, Object> filtered = Map.of("spuId", 2001L, "sort", "LATEST", "hasImages", true,
                            "ratingGroup", ratingGroup, "limit", 10, "offset", 20L);
                    for (String mapperMethod : java.util.List.of("listPublic", "countPublic")) {
                        String sql = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + "." + mapperMethod)
                                .getBoundSql(filtered).getSql();
                        assertTrue(sql.contains(predicate));
                        assertTrue(sql.contains("exists(select 1 from consumer_review_image"));
                    }
                });
        String aggregate = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".aggregateApproved")
                .getBoundSql(Map.of("spuId", 2001L)).getSql();
        assertTrue(aggregate.contains("from consumer_review where spu_id=? and status='APPROVED' and deleted_at is null"));

        String mine = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".listMine")
                .getBoundSql(Map.of("userId", 51L, "status", "APPROVED", "limit", 20, "offset", 0L))
                .getSql().toLowerCase(java.util.Locale.ROOT);
        assertTrue(mine.contains("deleted_at is null"));
        assertTrue(mine.contains("status=?"));

        String softDelete = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".softDelete")
                .getBoundSql(Map.of("reviewId", 9001L, "userId", 51L, "expectedVersion", 1,
                        "deletedAt", java.time.LocalDateTime.now())).getSql().toLowerCase(java.util.Locale.ROOT);
        assertTrue(softDelete.contains("where review_id=? and user_id=? and version=?"));
        assertTrue(softDelete.contains("and version<2147483647 and deleted_at is null"));

        String claim = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".insertOperation")
                .getBoundSql(Map.of("userId", 51L, "operation", "MAIN", "key", "review-operation-key-0001", "requestHash", "a".repeat(64)))
                .getSql().toLowerCase(java.util.Locale.ROOT);
        assertFalse(claim.contains("insert ignore"), "Seata must not record an ignored existing key as an inserted undo image");
        String append = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".append")
                .getBoundSql(Map.of("reviewId", 1L, "userId", 51L, "expectedVersion", 1,
                        "content", "new append", "appendCreatedAt", java.time.LocalDateTime.now())).getSql();
        assertTrue(append.contains("status='PENDING'"), "new appended content must be reviewed before becoming public");
        assertTrue(append.contains("reviewed_by=null"));
        assertTrue(append.contains("reviewed_at=null"));
        assertTrue(append.contains("and append_content is null and deleted_at is null"));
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

        String deleteMigration = java.nio.file.Files.readString(root.resolve(
                "database/migrations/20261221_consumer_review_soft_delete.sql"));
        String registry = java.nio.file.Files.readString(root.resolve("infra/local/migration-registry.json"));
        assertTrue(deleteMigration.contains("ADD COLUMN deleted_at DATETIME(3) NULL"));
        assertTrue(deleteMigration.contains("idx_consumer_review_public_active"));
        assertTrue(registry.contains("\"order\": 700"));
        assertTrue(registry.contains("20261221_consumer_review_soft_delete.sql"));
    }

    @Test
    void managementQueriesShareReviewTableAndKeepShopAndPublicationBoundaries() throws Exception {
        Configuration configuration = configuration();
        Map<String, Object> merchantParameters = Map.of("shopId", 501L, "keyword", "review!%", "replied", false,
                "limit", 20, "offset", 0L);
        String merchantRows = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".listMerchant")
                .getBoundSql(merchantParameters).getSql().toLowerCase(java.util.Locale.ROOT);
        String merchantCount = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".countMerchant")
                .getBoundSql(merchantParameters).getSql().toLowerCase(java.util.Locale.ROOT);
        assertTrue(merchantRows.contains("from consumer_review r where r.shop_id=? and r.status='approved' and r.deleted_at is null"));
        assertTrue(merchantCount.contains("r.shop_id=? and r.status='approved' and r.deleted_at is null"));
        assertTrue(merchantRows.contains("r.merchant_reply is null"));
        assertTrue(merchantRows.contains("escape '!'"));
        assertTrue(merchantCount.contains("escape '!'"));

        Map<String, Object> platformParameters = Map.of("status", "PENDING", "keyword", "earbuds",
                "limit", 20, "offset", 0L);
        String platformRows = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".listPlatform")
                .getBoundSql(platformParameters).getSql().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        String platformCount = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".countPlatform")
                .getBoundSql(platformParameters).getSql().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        assertTrue(platformRows.contains("from consumer_review r where r.deleted_at is null and r.status=?"));
        assertTrue(platformCount.contains("from consumer_review r where r.deleted_at is null and r.status=?"));
        assertFalse(platformRows.contains("consumer_review_moderation_history"));

        Configuration rewardConfiguration = new Configuration();
        rewardConfiguration.addMapper(ConsumerReviewMapper.class);
        String pendingRewardSql = rewardConfiguration.getMappedStatement(
                ConsumerReviewMapper.class.getName() + ".listPendingRewards")
                .getBoundSql(Map.of()).getSql().toLowerCase(java.util.Locale.ROOT);
        assertTrue(pendingRewardSql.contains("status='approved' and reward_eligible=1"));
        assertFalse(pendingRewardSql.contains("deleted_at is null"),
                "deleting an already-approved review must not strand its existing eligible reward retry");

        java.util.Map<String, Object> auditParameters = new java.util.HashMap<>();
        auditParameters.put("reviewId", 9001L); auditParameters.put("expectedVersion", 1);
        auditParameters.put("status", "APPROVED"); auditParameters.put("rejectionReason", null);
        auditParameters.put("reviewedBy", 701L); auditParameters.put("reviewedAt", java.time.LocalDateTime.now());
        auditParameters.put("rewardEligible", true); auditParameters.put("rewardGranted", false);
        auditParameters.put("rewardStatus", "ELIGIBLE_PENDING");
        String audit = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".audit")
                .getBoundSql(auditParameters)
                .getSql().toLowerCase(java.util.Locale.ROOT);
        assertTrue(audit.contains("where review_id=? and status='pending' and version=?"));
        assertTrue(audit.contains("reward_eligible=?"));
        assertTrue(audit.contains("version=version+1"));
        String reply = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".reply")
                .getBoundSql(Map.of("reviewId", 9001L, "shopId", 501L, "expectedVersion", 2,
                        "reply", "thanks", "repliedBy", 801L, "repliedAt", java.time.LocalDateTime.now()))
                .getSql().toLowerCase(java.util.Locale.ROOT);
        assertTrue(reply.contains("where review_id=? and shop_id=? and status='approved'"));
        assertTrue(reply.contains("and deleted_at is null"));
        assertTrue(reply.contains("and version=?"));
        String merchantLock = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".getMerchantForUpdate")
                .getBoundSql(Map.of("reviewId", 9001L, "shopId", 501L)).getSql().toLowerCase(java.util.Locale.ROOT);
        assertTrue(merchantLock.contains("where review_id=? and shop_id=? and status='approved' and deleted_at is null for update"),
                "tenant and publication checks must be applied before acquiring the row lock");

        String history = configuration.getMappedStatement(ConsumerReviewMapper.class.getName() + ".insertModerationHistory")
                .getBoundSql(Map.ofEntries(Map.entry("reviewId", 9001L), Map.entry("actorId", 701L), Map.entry("actorSysType", 2),
                        Map.entry("action", "PLATFORM_APPROVED"), Map.entry("fromStatus", "PENDING"), Map.entry("toStatus", "APPROVED"),
                        Map.entry("reason", ""), Map.entry("previousReply", ""), Map.entry("replyContent", ""), Map.entry("version", 2),
                        Map.entry("rewardEligible", true), Map.entry("rewardGranted", false), Map.entry("createdAt", java.time.LocalDateTime.now())))
                .getSql().toLowerCase(java.util.Locale.ROOT);
        assertTrue(history.contains("insert into consumer_review_moderation_history"));
        assertTrue(configuration.hasStatement(ConsumerReviewMapper.class.getName() + ".getModerationOperationForUpdate"));
    }

    @Test
    void merchantReplyClaimHasIndependentScopedUniqueKeyAndTransactionalRowLockQueries() throws Exception {
        Configuration configuration = configuration();
        Map<String, Object> parameters = Map.of("shopId", 501L, "actorId", 801L, "reviewId", 9001L,
                "key", "merchant-review-reply-key-0001", "requestHash", "a".repeat(64));
        String insert = configuration.getMappedStatement(ConsumerReviewMapper.class.getName()
                + ".insertMerchantReplyOperation").getBoundSql(parameters).getSql()
                .replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        assertTrue(insert.startsWith("insert into consumer_review_merchant_reply_operation"));
        assertFalse(insert.contains("insert ignore"));

        String lock = configuration.getMappedStatement(ConsumerReviewMapper.class.getName()
                + ".getMerchantReplyOperationForUpdate").getBoundSql(parameters).getSql()
                .replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        assertTrue(lock.contains("where shop_id=? and actor_id=? and review_id=?"));
        assertTrue(lock.contains("and idempotency_key=? for update"));

        String complete = configuration.getMappedStatement(ConsumerReviewMapper.class.getName()
                + ".completeMerchantReplyOperation").getBoundSql(Map.of("shopId", 501L, "actorId", 801L,
                "reviewId", 9001L, "key", "merchant-review-reply-key-0001", "requestHash", "a".repeat(64),
                "resultJson", "9001")).getSql().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
        assertTrue(complete.contains("set status='completed',result_json=?"));
        assertTrue(complete.contains("and request_hash=? and status='processing'"));

        java.nio.file.Path root = java.nio.file.Path.of("").toAbsolutePath();
        while (root != null && !java.nio.file.Files.exists(root.resolve(
                "database/migrations/20261203_consumer_review_merchant_reply_idempotency.sql"))) {
            root = root.getParent();
        }
        assertNotNull(root, "repository root with the merchant reply idempotency migration");
        String migration = java.nio.file.Files.readString(root.resolve(
                "database/migrations/20261203_consumer_review_merchant_reply_idempotency.sql"));
        assertTrue(migration.contains("PRIMARY KEY (shop_id,actor_id,review_id,idempotency_key)"));
        assertTrue(migration.contains("ENGINE=InnoDB"));
        assertTrue(migration.contains("at least the required 24-hour window"));
    }

    @Test
    void moderationMigrationStoresAuditAndEligibilityButNeverClaimsUnbackedPoints() throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of("").toAbsolutePath();
        while (root != null && !java.nio.file.Files.exists(root.resolve("database/migrations/20261202_consumer_review_moderation.sql"))) {
            root = root.getParent();
        }
        assertNotNull(root, "repository root with the moderation migration");
        String migration = java.nio.file.Files.readString(root.resolve("database/migrations/20261202_consumer_review_moderation.sql"));
        assertTrue(migration.contains("consumer_review_moderation_history"));
        assertTrue(migration.contains("consumer_review_moderation_operation"));
        assertTrue(migration.contains("reward_eligible"));
        assertTrue(migration.contains("reward_granted=0"));
        assertTrue(migration.contains("ELIGIBLE_PENDING"));
        assertTrue(migration.contains("information_schema.columns"), "DDL is guarded for repeated local startup");
    }

    private Configuration configuration() throws Exception {
        Configuration configuration = new Configuration();
        String resource = "mapper/ConsumerReviewMapper.xml";
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input);
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
        return configuration;
    }
}
