-- BE-06 additive migration. Run against the existing mall4cloud_payment schema after the upstream DDL.
USE mall4cloud_payment;

CREATE TABLE IF NOT EXISTS checkout_payment_attempt (
  attempt_id CHAR(36) NOT NULL,
  payment_group_id CHAR(36) NOT NULL,
  user_id BIGINT NOT NULL,
  idempotency_key VARCHAR(128) NOT NULL,
  request_digest CHAR(64) NOT NULL,
  channel VARCHAR(24) NOT NULL,
  pay_id BIGINT NOT NULL,
  payable_fee BIGINT NOT NULL,
  currency CHAR(3) NOT NULL DEFAULT 'CNY',
  status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
  provider_trade_no VARCHAR(128) NULL,
  failure_reason VARCHAR(512) NULL,
  paid_fee BIGINT NULL,
  paid_at_epoch_ms BIGINT NULL COMMENT 'UTC epoch milliseconds',
  expires_at_epoch_ms BIGINT NOT NULL COMMENT 'UTC epoch milliseconds',
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (attempt_id),
  UNIQUE KEY uk_checkout_attempt_request (user_id, idempotency_key),
  UNIQUE KEY uk_checkout_attempt_pay_id (pay_id),
  KEY idx_checkout_attempt_group_status (payment_group_id, status, create_time),
  KEY idx_checkout_attempt_user (user_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='BE-06 server-verified payment attempts';
