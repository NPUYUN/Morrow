-- Logically delete consumer reviews while retaining the order-line uniqueness fact,
-- reward ledger references, and moderation history for audit.
USE mall4cloud_product;

SET @morrow_review_delete_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.columns
    WHERE table_schema=DATABASE() AND table_name='consumer_review' AND column_name='deleted_at'),
  'SELECT 1',
  'ALTER TABLE consumer_review ADD COLUMN deleted_at DATETIME(3) NULL COMMENT ''UTC time when the owner deleted the review'''
);
PREPARE morrow_review_delete_statement FROM @morrow_review_delete_ddl;
EXECUTE morrow_review_delete_statement;
DEALLOCATE PREPARE morrow_review_delete_statement;

SET @morrow_review_delete_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='consumer_review' AND index_name='idx_consumer_review_owner_active'),
  'SELECT 1',
  'ALTER TABLE consumer_review ADD KEY idx_consumer_review_owner_active (user_id,deleted_at,created_at,review_id)'
);
PREPARE morrow_review_delete_statement FROM @morrow_review_delete_ddl;
EXECUTE morrow_review_delete_statement;
DEALLOCATE PREPARE morrow_review_delete_statement;

SET @morrow_review_delete_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.statistics
    WHERE table_schema=DATABASE() AND table_name='consumer_review' AND index_name='idx_consumer_review_public_active'),
  'SELECT 1',
  'ALTER TABLE consumer_review ADD KEY idx_consumer_review_public_active (spu_id,status,deleted_at,created_at,review_id)'
);
PREPARE morrow_review_delete_statement FROM @morrow_review_delete_ddl;
EXECUTE morrow_review_delete_statement;
DEALLOCATE PREPARE morrow_review_delete_statement;
