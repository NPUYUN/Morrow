-- Additive, repeat-safe consumer registration consent ledger.
-- Existing accounts are intentionally not backfilled because their agreement version is unknown.
USE mall4cloud_user;

CREATE TABLE IF NOT EXISTS user_legal_consent (
  user_id BIGINT NOT NULL,
  document_type VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  document_version VARCHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL,
  accepted_at DATETIME(3) NOT NULL,
  accepted_ip VARCHAR(45) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT '',
  source VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  PRIMARY KEY (user_id, document_type, document_version),
  KEY idx_user_consent_time (user_id, accepted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci
  COMMENT='Consumer legal consent evidence recorded during AUTH-008';

-- Preflight: SELECT COUNT(*) FROM user_legal_consent;
-- No user, auth_account, order, address, inventory or session rows are rewritten.
