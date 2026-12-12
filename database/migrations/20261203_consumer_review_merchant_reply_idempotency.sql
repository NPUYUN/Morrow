-- Target database: mall4cloud_product. Additive migration for M-REV-03 only.
-- Claims, reply CAS, moderation history, and completion share one local transaction.
-- Rows are intentionally retained indefinitely (at least the required 24-hour window).
USE mall4cloud_product;

CREATE TABLE IF NOT EXISTS consumer_review_merchant_reply_operation (
  shop_id BIGINT UNSIGNED NOT NULL,
  actor_id BIGINT UNSIGNED NOT NULL,
  review_id BIGINT UNSIGNED NOT NULL,
  idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PROCESSING',
  result_json VARCHAR(32) NULL COMMENT 'reviewId; authorized current projection is rebuilt from consumer_review',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (shop_id,actor_id,review_id,idempotency_key),
  KEY idx_consumer_review_merchant_reply_operation_created (created_at),
  CONSTRAINT chk_consumer_review_merchant_reply_operation_status
    CHECK (status IN ('PROCESSING','COMPLETED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
  COMMENT='Persistent idempotency claims for merchant buyer-review replies';
