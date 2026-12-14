-- Target database: mall4cloud_product. Extends the existing consumer_review fact;
-- this does not touch spu_review_state (merchant product sale approval).
-- The migration is safe to re-run and never invents granted reward points.
USE mall4cloud_product;

SET @morrow_review_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='consumer_review' AND column_name='reviewed_by'),
  'SELECT 1', 'ALTER TABLE consumer_review ADD COLUMN reviewed_by BIGINT UNSIGNED NULL COMMENT ''Platform moderator user ID'''
);
PREPARE morrow_review_statement FROM @morrow_review_ddl; EXECUTE morrow_review_statement; DEALLOCATE PREPARE morrow_review_statement;

SET @morrow_review_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='consumer_review' AND column_name='reviewed_at'),
  'SELECT 1', 'ALTER TABLE consumer_review ADD COLUMN reviewed_at DATETIME(3) NULL COMMENT ''Latest moderation decision time in UTC'''
);
PREPARE morrow_review_statement FROM @morrow_review_ddl; EXECUTE morrow_review_statement; DEALLOCATE PREPARE morrow_review_statement;

SET @morrow_review_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='consumer_review' AND column_name='merchant_reply'),
  'SELECT 1', 'ALTER TABLE consumer_review ADD COLUMN merchant_reply VARCHAR(2000) NULL COMMENT ''Persisted merchant reply'''
);
PREPARE morrow_review_statement FROM @morrow_review_ddl; EXECUTE morrow_review_statement; DEALLOCATE PREPARE morrow_review_statement;

SET @morrow_review_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='consumer_review' AND column_name='merchant_replied_by'),
  'SELECT 1', 'ALTER TABLE consumer_review ADD COLUMN merchant_replied_by BIGINT UNSIGNED NULL COMMENT ''Merchant staff user ID'''
);
PREPARE morrow_review_statement FROM @morrow_review_ddl; EXECUTE morrow_review_statement; DEALLOCATE PREPARE morrow_review_statement;

SET @morrow_review_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='consumer_review' AND column_name='merchant_replied_at'),
  'SELECT 1', 'ALTER TABLE consumer_review ADD COLUMN merchant_replied_at DATETIME(3) NULL COMMENT ''Latest merchant reply time in UTC'''
);
PREPARE morrow_review_statement FROM @morrow_review_ddl; EXECUTE morrow_review_statement; DEALLOCATE PREPARE morrow_review_statement;

SET @morrow_review_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='consumer_review' AND column_name='reward_eligible'),
  'SELECT 1', 'ALTER TABLE consumer_review ADD COLUMN reward_eligible TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''Approval-backed qualification; separate from points grant'''
);
PREPARE morrow_review_statement FROM @morrow_review_ddl; EXECUTE morrow_review_statement; DEALLOCATE PREPARE morrow_review_statement;

SET @morrow_review_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='consumer_review' AND column_name='reward_granted'),
  'SELECT 1', 'ALTER TABLE consumer_review ADD COLUMN reward_granted TINYINT(1) NOT NULL DEFAULT 0 COMMENT ''True only after a verified points ledger grant'''
);
PREPARE morrow_review_statement FROM @morrow_review_ddl; EXECUTE morrow_review_statement; DEALLOCATE PREPARE morrow_review_statement;

SET @morrow_review_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='consumer_review' AND column_name='reward_status'),
  'SELECT 1', 'ALTER TABLE consumer_review ADD COLUMN reward_status VARCHAR(24) NOT NULL DEFAULT ''NOT_ELIGIBLE'' COMMENT ''NOT_ELIGIBLE, ELIGIBLE_PENDING, GRANTED'''
);
PREPARE morrow_review_statement FROM @morrow_review_ddl; EXECUTE morrow_review_statement; DEALLOCATE PREPARE morrow_review_statement;

-- Backfill eligibility for prior approved rows only. This is not a grant; the
-- absent points ledger keeps reward_granted false. The predicate is repeat-safe.
UPDATE consumer_review r
SET r.reward_eligible=1,r.reward_status='ELIGIBLE_PENDING'
WHERE r.status='APPROVED' AND r.reward_eligible=0 AND r.reward_granted=0
  AND (CHAR_LENGTH(r.content)>=20
       OR EXISTS(SELECT 1 FROM consumer_review_image i WHERE i.review_id=r.review_id AND i.stage='MAIN')
       OR CHAR_LENGTH(COALESCE(r.append_content,''))>=20
       OR EXISTS(SELECT 1 FROM consumer_review_image i WHERE i.review_id=r.review_id AND i.stage='APPEND'));

SET @morrow_review_ddl := IF(
  EXISTS(SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='consumer_review' AND index_name='idx_consumer_review_shop_status_created'),
  'SELECT 1', 'ALTER TABLE consumer_review ADD KEY idx_consumer_review_shop_status_created (shop_id,status,created_at,review_id)'
);
PREPARE morrow_review_statement FROM @morrow_review_ddl; EXECUTE morrow_review_statement; DEALLOCATE PREPARE morrow_review_statement;

CREATE TABLE IF NOT EXISTS consumer_review_moderation_history (
  history_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  review_id BIGINT UNSIGNED NOT NULL,
  actor_id BIGINT UNSIGNED NOT NULL,
  actor_sys_type TINYINT UNSIGNED NOT NULL COMMENT '0 consumer append, 1 merchant reply, 2 platform moderation',
  action VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  from_status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  to_status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  reason VARCHAR(500) NULL,
  previous_reply VARCHAR(2000) NULL,
  reply_content VARCHAR(2000) NULL,
  version INT UNSIGNED NOT NULL,
  reward_eligible TINYINT(1) NOT NULL,
  reward_granted TINYINT(1) NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL,
  PRIMARY KEY (history_id),
  KEY idx_consumer_review_history_review (review_id,history_id),
  KEY idx_consumer_review_history_actor (actor_sys_type,actor_id,created_at),
  CONSTRAINT fk_consumer_review_history_review FOREIGN KEY (review_id)
    REFERENCES consumer_review(review_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS consumer_review_moderation_operation (
  actor_sys_type TINYINT UNSIGNED NOT NULL,
  actor_id BIGINT UNSIGNED NOT NULL,
  operation VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PROCESSING',
  result_json VARCHAR(32) NULL COMMENT 'reviewId; projection is rebuilt from the single consumer_review row',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (actor_sys_type,actor_id,operation,idempotency_key),
  CONSTRAINT chk_consumer_review_moderation_actor CHECK (actor_sys_type=2),
  CONSTRAINT chk_consumer_review_moderation_operation CHECK (operation='PLATFORM_AUDIT'),
  CONSTRAINT chk_consumer_review_moderation_status CHECK (status IN ('PROCESSING','COMPLETED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
