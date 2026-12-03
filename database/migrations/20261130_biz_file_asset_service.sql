-- Additive FILE-001..004 storage metadata and business-reference tables.
-- Historical attach_file rows stay legacy/unverified and are never promoted here.
USE mall4cloud_biz;

CREATE TABLE IF NOT EXISTS morrow_file_asset (
  file_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  owner_sys_type TINYINT NOT NULL,
  owner_user_id BIGINT UNSIGNED NOT NULL,
  tenant_id BIGINT UNSIGNED DEFAULT NULL,
  scene VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  file_name VARCHAR(200) NOT NULL,
  declared_content_type VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  content_type VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  declared_size BIGINT UNSIGNED NOT NULL,
  file_size BIGINT UNSIGNED DEFAULT NULL,
  declared_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  private_file TINYINT(1) NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  bucket_name VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL COMMENT 'final READY object bucket',
  staging_bucket VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  staging_object_key VARCHAR(512) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  snapshot_object_key VARCHAR(512) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  object_key VARCHAR(512) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  expires_at DATETIME(3) NOT NULL,
  complete_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  complete_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  scan_state VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'NOT_STARTED',
  failure_code VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  version INT UNSIGNED NOT NULL DEFAULT 1,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  deleted_at DATETIME(3) DEFAULT NULL,
  PRIMARY KEY (file_id),
  KEY idx_morrow_file_owner (owner_sys_type,owner_user_id,tenant_id,status,file_id),
  KEY idx_morrow_file_scan (status,scan_state,updated_at),
  KEY idx_morrow_file_expiry (status,expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Verified upload lifecycle; legacy AttachFile rows are not trusted';

CREATE TABLE IF NOT EXISTS morrow_file_reference (
  reference_row_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  file_id BIGINT UNSIGNED NOT NULL,
  reference_type VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  reference_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  owner_sys_type TINYINT NOT NULL,
  owner_user_id BIGINT UNSIGNED NOT NULL,
  tenant_id BIGINT UNSIGNED DEFAULT NULL,
  scene VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  released_at DATETIME(3) DEFAULT NULL,
  active_reference TINYINT DEFAULT 1 COMMENT '1 while active; release writes NULL in the same transaction',
  PRIMARY KEY (reference_row_id),
  UNIQUE KEY uq_morrow_file_reference_active (file_id,reference_type,reference_id,active_reference),
  KEY idx_morrow_file_reference (file_id,released_at),
  KEY idx_morrow_reference_owner (owner_sys_type,owner_user_id,scene)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Verified file references; active references prevent concurrent delete';

-- Earlier local copies used a generated active marker. AT undo must be able to write
-- the full row image, so upgrade that stored generated column to an ordinary column.
-- MySQL preserves existing stored values when converting STORED generated -> ordinary.
SET @morrow_file_active_marker_upgrade = IF(
  EXISTS(SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='morrow_file_reference'
      AND COLUMN_NAME='active_reference' AND EXTRA LIKE '%GENERATED%'),
  'ALTER TABLE morrow_file_reference MODIFY COLUMN active_reference TINYINT NULL DEFAULT 1 COMMENT ''1 while active; release writes NULL in the same transaction''',
  'SELECT 1');
PREPARE morrow_file_marker_stmt FROM @morrow_file_active_marker_upgrade;
EXECUTE morrow_file_marker_stmt;
DEALLOCATE PREPARE morrow_file_marker_stmt;

-- Safe preflight: old uploads deliberately remain outside the trusted FILE asset store.
SELECT COUNT(*) AS legacy_attach_file_rows FROM attach_file;
SELECT status,COUNT(*) AS file_count FROM morrow_file_asset GROUP BY status;
