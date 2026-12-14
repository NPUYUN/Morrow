USE mall4cloud_order;
CREATE TABLE IF NOT EXISTS checkout_replacement_recovery (
 quote_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
 user_id BIGINT NOT NULL,idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 source_group VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 prepared TINYINT NOT NULL DEFAULT 0,status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 attempts INT NOT NULL DEFAULT 0,next_attempt_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
 UNIQUE KEY uq_recovery_user_key(user_id,idempotency_key),KEY idx_recovery_pending(status,next_attempt_at),KEY idx_recovery_source(source_group,prepared,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS checkout_requote_intent (
 user_id BIGINT NOT NULL,idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,quote_id CHAR(36) NULL,
 created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),PRIMARY KEY(user_id,idempotency_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
