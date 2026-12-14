-- Additive, repeat-safe product review/version migration.
-- Existing rows are deliberately marked LEGACY_UNVERIFIED. No historical product is
-- silently approved; stock, SKU, reservations and order references are untouched.
USE mall4cloud_product;

SET @has_review_status := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='spu' AND column_name='review_status');
SET @ddl := IF(@has_review_status=0,
  'ALTER TABLE spu ADD COLUMN review_status VARCHAR(32) NOT NULL DEFAULT ''LEGACY_UNVERIFIED'' COMMENT ''Review workflow state'' AFTER status',
  'SELECT ''spu.review_status already present'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

SET @has_sku_img_file := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='sku' AND column_name='img_file_id');
SET @ddl := IF(@has_sku_img_file=0,
  'ALTER TABLE sku ADD COLUMN img_file_id BIGINT UNSIGNED DEFAULT NULL COMMENT ''Verified biz.attach_file ID'' AFTER img_url',
  'SELECT ''sku.img_file_id already present'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

SET @main_url_length := (SELECT COALESCE(character_maximum_length,0) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='spu' AND column_name='main_img_url');
SET @ddl := IF(@main_url_length<2048,
  'ALTER TABLE spu MODIFY COLUMN main_img_url VARCHAR(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT ''商品介绍主图''',
  'SELECT ''spu.main_img_url already wide enough'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

SET @images_data_type := (SELECT LOWER(data_type) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='spu' AND column_name='img_urls');
SET @ddl := IF(@images_data_type NOT IN ('mediumtext','longtext'),
  'ALTER TABLE spu MODIFY COLUMN img_urls MEDIUMTEXT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT ''商品图片 多个图片逗号分隔''',
  'SELECT ''spu.img_urls already supports v1 gallery'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

SET @sku_url_length := (SELECT COALESCE(character_maximum_length,0) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='sku' AND column_name='img_url');
SET @ddl := IF(@sku_url_length<2048,
  'ALTER TABLE sku MODIFY COLUMN img_url VARCHAR(2048) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci DEFAULT NULL COMMENT ''sku图片''',
  'SELECT ''sku.img_url already wide enough'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

SET @has_review_reason := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='spu' AND column_name='review_reason');
SET @ddl := IF(@has_review_reason=0,
  'ALTER TABLE spu ADD COLUMN review_reason VARCHAR(500) DEFAULT NULL COMMENT ''Latest platform review/offline reason'' AFTER review_status',
  'SELECT ''spu.review_reason already present'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

SET @has_product_version := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='spu' AND column_name='version');
SET @ddl := IF(@has_product_version=0,
  'ALTER TABLE spu ADD COLUMN version INT NOT NULL DEFAULT 1 COMMENT ''Product content and workflow version; independent from inventory'' AFTER review_reason',
  'SELECT ''spu.version already present'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

SET @has_main_file := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='spu' AND column_name='main_img_file_id');
SET @ddl := IF(@has_main_file=0,
  'ALTER TABLE spu ADD COLUMN main_img_file_id BIGINT UNSIGNED DEFAULT NULL COMMENT ''Verified biz.attach_file ID'' AFTER main_img_url',
  'SELECT ''spu.main_img_file_id already present'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

SET @has_image_files := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='spu' AND column_name='image_file_ids');
SET @ddl := IF(@has_image_files=0,
  'ALTER TABLE spu ADD COLUMN image_file_ids VARCHAR(200) DEFAULT NULL COMMENT ''Comma-separated verified biz.attach_file IDs'' AFTER main_img_file_id',
  'SELECT ''spu.image_file_ids already present'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

SET @has_seven_day := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='spu' AND column_name='supports_seven_day');
SET @ddl := IF(@has_seven_day=0,
  'ALTER TABLE spu ADD COLUMN supports_seven_day TINYINT(1) DEFAULT NULL COMMENT ''Seven-day return policy'' AFTER image_file_ids',
  'SELECT ''spu.supports_seven_day already present'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

-- Repair only incomplete migration metadata. Never infer APPROVED from old status=1.
UPDATE spu SET review_status='LEGACY_UNVERIFIED' WHERE review_status IS NULL OR review_status='';
UPDATE spu SET version=1 WHERE version IS NULL OR version=0;

SET @has_review_queue_index := (SELECT COUNT(*) FROM information_schema.statistics
  WHERE table_schema=DATABASE() AND table_name='spu' AND index_name='idx_spu_review_queue');
SET @ddl := IF(@has_review_queue_index=0,
  'ALTER TABLE spu ADD KEY idx_spu_review_queue (review_status,shop_id,update_time,spu_id)',
  'SELECT ''spu review queue index already present'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

CREATE TABLE IF NOT EXISTS product_spu_review_history (
  history_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  spu_id BIGINT UNSIGNED NOT NULL,
  shop_id BIGINT NOT NULL,
  actor_id BIGINT NOT NULL,
  actor_sys_type TINYINT NOT NULL,
  action VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  from_status VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  to_status VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  reason VARCHAR(500) DEFAULT NULL,
  version INT NOT NULL,
  idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (history_id),
  KEY idx_spu_review_history (spu_id,history_id),
  KEY idx_spu_review_actor (actor_sys_type,actor_id,history_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Append-only product review and sales state history';

CREATE TABLE IF NOT EXISTS product_spu_operation (
  sys_type TINYINT NOT NULL,
  user_id BIGINT NOT NULL,
  operation VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  spu_id BIGINT UNSIGNED NOT NULL,
  idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PROCESSING',
  result_json LONGTEXT DEFAULT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (sys_type,user_id,operation,spu_id,idempotency_key),
  KEY idx_product_spu_operation_status (status,update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Idempotent platform review/offline operations';

-- Migration preflight / follow-up checklist (run manually before enabling routes):
-- SELECT review_status,status,COUNT(*) FROM spu GROUP BY review_status,status;
-- Existing rows stay LEGACY_UNVERIFIED until an authorized human review is recorded.
-- Do not rewrite status, sku_stock, sku_stock_lock, order_item, or checkout snapshots here.
