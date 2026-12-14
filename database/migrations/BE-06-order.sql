-- BE-06 additive migration. Run against the existing mall4cloud_order schema after the upstream DDL.
USE mall4cloud_order;

CREATE TABLE IF NOT EXISTS checkout_quote (
  quote_id CHAR(36) NOT NULL,
  user_id BIGINT NOT NULL,
  address_id BIGINT NOT NULL,
  submit_token CHAR(64) NOT NULL,
  status VARCHAR(24) NOT NULL DEFAULT 'CREATED',
  expires_at_epoch_ms BIGINT NOT NULL COMMENT 'UTC epoch milliseconds',
  request_json LONGTEXT NOT NULL,
  snapshot_json LONGTEXT NOT NULL,
  address_snapshot_json LONGTEXT NOT NULL COMMENT 'Frozen owner-verified address data for checkout audit',
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (quote_id),
  UNIQUE KEY uk_checkout_quote_token (user_id, submit_token),
  KEY idx_checkout_quote_expiry (status, expires_at_epoch_ms),
  KEY idx_checkout_quote_user (user_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='BE-06 five-minute checkout quote snapshots';

CREATE TABLE IF NOT EXISTS checkout_submission (
  user_id BIGINT NOT NULL,
  idempotency_key VARCHAR(128) NOT NULL,
  request_digest CHAR(64) NOT NULL,
  quote_id CHAR(36) NOT NULL,
  status VARCHAR(24) NOT NULL DEFAULT 'PROCESSING',
  result_json LONGTEXT NULL,
  error_json LONGTEXT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (user_id, idempotency_key),
  KEY idx_checkout_submission_quote (quote_id),
  KEY idx_checkout_submission_status (status, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='BE-06 durable submit idempotency state';

CREATE TABLE IF NOT EXISTS checkout_payment_group (
  payment_group_id CHAR(36) NOT NULL,
  user_id BIGINT NOT NULL,
  payable_fee BIGINT NOT NULL,
  currency CHAR(3) NOT NULL DEFAULT 'CNY',
  expires_at_epoch_ms BIGINT NOT NULL COMMENT 'UTC epoch milliseconds; original 30-minute deadline',
  status VARCHAR(24) NOT NULL DEFAULT 'OPEN',
  settlement_attempt_id CHAR(36) NULL,
  version BIGINT NOT NULL DEFAULT 0,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (payment_group_id),
  KEY idx_checkout_group_user_status (user_id, status, expires_at_epoch_ms),
  KEY idx_checkout_group_settlement (settlement_attempt_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='BE-06 cross-shop payment group and audit state';

CREATE TABLE IF NOT EXISTS checkout_payment_group_order (
  payment_group_id CHAR(36) NOT NULL,
  order_id BIGINT NOT NULL,
  active TINYINT NOT NULL DEFAULT 1,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (payment_group_id, order_id),
  KEY idx_checkout_group_order_active (order_id, active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='BE-06 child orders belonging to one payment group';
