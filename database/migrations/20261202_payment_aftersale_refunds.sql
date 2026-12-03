-- Ordinary approved aftersale refunds use a separate ledger from exceptional late-payment refunds.
-- Run as an additive migration against mall4cloud_payment; do not rewrite legacy refund intents.
USE mall4cloud_leaf;
INSERT INTO leaf_alloc(biz_tag,max_id,step,description,random_step) VALUES
 ('mall4cloud-payment-aftersale-refund',1000000000000,1000,'Ordinary aftersale refund identifiers',10)
ON DUPLICATE KEY UPDATE biz_tag=VALUES(biz_tag);
USE mall4cloud_payment;

CREATE TABLE IF NOT EXISTS checkout_aftersale_refund (
  refund_id VARCHAR(19) NOT NULL COMMENT 'Leaf positive decimal ID, public contract string',
  authorization_id VARCHAR(80) NOT NULL,
  business_key VARCHAR(80) NOT NULL COMMENT 'Stable key aftersale:{aftersaleId}',
  aftersale_id VARCHAR(19) NOT NULL,
  authorization_version BIGINT NOT NULL,
  authorization_digest CHAR(64) NOT NULL,
  authorization_snapshot_json LONGTEXT NOT NULL COMMENT 'Immutable approved per-line amount/quantity and freight facts',
  attempt_id CHAR(36) NOT NULL,
  payment_group_id CHAR(36) NOT NULL,
  user_id BIGINT NOT NULL,
  shop_id BIGINT NOT NULL,
  order_id BIGINT NOT NULL,
  order_payable_fee BIGINT NOT NULL COMMENT 'Trusted allocation for this child order only',
  amount_fee BIGINT NOT NULL COMMENT 'CNY fen, explicit provider refund amount',
  currency CHAR(3) NOT NULL,
  channel VARCHAR(24) NOT NULL,
  mode VARCHAR(16) NOT NULL COMMENT 'Internal only; not exposed in public Refund',
  status VARCHAR(24) NOT NULL,
  provider_refund_id VARCHAR(128) NULL,
  failure_reason VARCHAR(500) NULL,
  version BIGINT NOT NULL DEFAULT 1,
  pure_cash_only TINYINT(1) NOT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  completed_time DATETIME(3) NULL,
  PRIMARY KEY (refund_id),
  UNIQUE KEY uk_aftersale_refund_business (business_key),
  UNIQUE KEY uk_aftersale_refund_authorization (authorization_id),
  UNIQUE KEY uk_aftersale_refund_provider (provider_refund_id),
  KEY idx_aftersale_refund_attempt_status (attempt_id, status),
  KEY idx_aftersale_refund_order_status (attempt_id, order_id, status),
  KEY idx_aftersale_refund_user_time (user_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Auditable cash refund ledger for approved aftersales';

CREATE TABLE IF NOT EXISTS checkout_aftersale_refund_outbox (
  event_id VARCHAR(80) NOT NULL,
  refund_id VARCHAR(19) NOT NULL,
  event_version BIGINT NOT NULL,
  payload_json JSON NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  attempt_count INT NOT NULL DEFAULT 0,
  next_attempt_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  delivered_time DATETIME(3) NULL,
  PRIMARY KEY (event_id),
  UNIQUE KEY uk_aftersale_refund_event_version (refund_id, event_version),
  KEY idx_aftersale_refund_outbox_pending (status, next_attempt_time, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='At-least-once aftersale refund result notification';
