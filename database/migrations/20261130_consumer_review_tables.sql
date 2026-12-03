-- Target database: mall4cloud_product. Consumer reviews are independent of spu_review_state,
-- which continues to represent merchant product sale approval.
USE mall4cloud_product;
CREATE TABLE IF NOT EXISTS consumer_review (
  review_id BIGINT UNSIGNED NOT NULL,
  order_item_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  spu_id BIGINT UNSIGNED NOT NULL,
  shop_id BIGINT UNSIGNED NOT NULL,
  rating TINYINT UNSIGNED NOT NULL,
  logistics_rating TINYINT UNSIGNED NULL,
  service_rating TINYINT UNSIGNED NULL,
  content VARCHAR(2000) NOT NULL,
  anonymous TINYINT(1) NOT NULL,
  nickname_snapshot VARCHAR(80) NOT NULL,
  avatar_url_snapshot VARCHAR(2048) NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  rejection_reason VARCHAR(500) NULL,
  created_at DATETIME(3) NOT NULL,
  append_deadline DATETIME(3) NOT NULL,
  append_content VARCHAR(2000) NULL,
  append_created_at DATETIME(3) NULL,
  version INT UNSIGNED NOT NULL DEFAULT 1,
  PRIMARY KEY (review_id),
  UNIQUE KEY uk_consumer_review_order_item (order_item_id),
  KEY idx_consumer_review_user_created (user_id, created_at, review_id),
  KEY idx_consumer_review_public (spu_id, status, created_at, review_id),
  CONSTRAINT chk_consumer_review_rating CHECK (rating BETWEEN 1 AND 5),
  CONSTRAINT chk_consumer_review_status CHECK (status IN ('PENDING','APPROVED','REJECTED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS consumer_review_image (
  review_id BIGINT UNSIGNED NOT NULL,
  stage VARCHAR(8) NOT NULL,
  file_id VARCHAR(19) NOT NULL,
  image_url VARCHAR(2048) NOT NULL,
  position TINYINT UNSIGNED NOT NULL,
  PRIMARY KEY (review_id, stage, position),
  UNIQUE KEY uk_consumer_review_stage_file (review_id, stage, file_id),
  CONSTRAINT fk_consumer_review_image_review FOREIGN KEY (review_id)
    REFERENCES consumer_review(review_id) ON DELETE CASCADE,
  CONSTRAINT chk_consumer_review_image_stage CHECK (stage IN ('MAIN','APPEND'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS consumer_review_operation (
  user_id BIGINT UNSIGNED NOT NULL,
  operation VARCHAR(16) NOT NULL,
  idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PROCESSING',
  result_json VARCHAR(32) NULL COMMENT 'reviewId as a decimal string; projection is rebuilt from current review state',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (user_id, operation, idempotency_key),
  CONSTRAINT chk_consumer_review_operation CHECK (operation IN ('MAIN','APPEND'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
