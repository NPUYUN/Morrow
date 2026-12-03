-- BE-06/07 follow-up: stable trades, payment create/close fence and recoverable refund intents.
-- Additive only. Run the two checkout conflict preflights before applying.

USE mall4cloud_order;

-- Mall4Cloud's base schema already has a nullable INT version column. Keep its
-- existing optimistic-lock values, initialize only NULL historical rows, and widen it.
UPDATE `order` SET version=1 WHERE version IS NULL;
ALTER TABLE `order` MODIFY COLUMN version BIGINT NOT NULL DEFAULT 1 COMMENT '订单版本号，每处理一次订单，版本号+1';

CREATE TABLE IF NOT EXISTS checkout_order_operation (
  user_id BIGINT NOT NULL,
  operation_path VARCHAR(255) NOT NULL,
  idempotency_key VARCHAR(128) NOT NULL,
  request_digest CHAR(64) NOT NULL,
  status VARCHAR(24) NOT NULL DEFAULT 'PROCESSING',
  result_json LONGTEXT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (user_id,operation_path,idempotency_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Idempotent consumer order actions';

CREATE TABLE IF NOT EXISTS checkout_trade (
  trade_id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  active_payment_group_id CHAR(36) NULL,
  expires_at_epoch_ms BIGINT NOT NULL,
  status VARCHAR(24) NOT NULL DEFAULT 'PENDING',
  version BIGINT NOT NULL DEFAULT 0,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (trade_id),
  UNIQUE KEY uk_checkout_trade_active_group (active_payment_group_id),
  KEY idx_checkout_trade_user (user_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Stable trade across replaceable payment groups';

ALTER TABLE checkout_payment_group ADD COLUMN trade_id BIGINT NULL AFTER payment_group_id;

-- Preserve existing payment groups and allocate a stable decimal Long trade ID to each.
INSERT IGNORE INTO checkout_trade(user_id,active_payment_group_id,expires_at_epoch_ms,status,version,create_time,update_time)
SELECT user_id,payment_group_id,expires_at_epoch_ms,
       CASE WHEN status='PAID' THEN 'SUCCEEDED' WHEN status IN ('EXPIRED','REPLACED') THEN 'CLOSED' ELSE 'PENDING' END,
       version,create_time,update_time
FROM checkout_payment_group
ORDER BY create_time,payment_group_id;

UPDATE checkout_payment_group pg
JOIN checkout_trade t ON t.active_payment_group_id=pg.payment_group_id
SET pg.trade_id=t.trade_id
WHERE pg.trade_id IS NULL;

UPDATE checkout_payment_group SET version=1 WHERE version=0;

ALTER TABLE checkout_payment_group MODIFY COLUMN trade_id BIGINT NOT NULL;

USE mall4cloud_payment;

CREATE TABLE IF NOT EXISTS checkout_payment_fence (
  payment_group_id CHAR(36) NOT NULL,
  user_id BIGINT NOT NULL,
  fence_state VARCHAR(24) NOT NULL DEFAULT 'OPEN',
  version BIGINT NOT NULL DEFAULT 0,
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (payment_group_id),
  KEY idx_checkout_fence_user (user_id, fence_state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Durable serialization fence for create, close and resume';

ALTER TABLE checkout_payment_attempt
  ADD COLUMN operation_path VARCHAR(255) NOT NULL DEFAULT '/mall4cloud_payment/a/payment/groups/legacy/attempts' AFTER idempotency_key,
  DROP INDEX uk_checkout_attempt_request,
  ADD UNIQUE KEY uk_checkout_attempt_request (user_id,operation_path,idempotency_key),
  ADD COLUMN mode VARCHAR(16) NOT NULL DEFAULT 'SANDBOX' AFTER channel,
  DROP INDEX uk_checkout_attempt_one_open_group,
  DROP COLUMN open_group_id,
  ADD COLUMN open_group_id CHAR(36)
    GENERATED ALWAYS AS (
      CASE WHEN status IN ('CREATING','PENDING','PROCESSING','UNKNOWN') THEN payment_group_id ELSE NULL END
    ) STORED,
  ADD UNIQUE KEY uk_checkout_attempt_one_open_group (open_group_id);

CREATE TABLE IF NOT EXISTS checkout_payment_operation (
  user_id BIGINT NOT NULL,
  operation_path VARCHAR(255) NOT NULL,
  idempotency_key VARCHAR(128) NOT NULL,
  request_digest CHAR(64) NOT NULL,
  status VARCHAR(24) NOT NULL DEFAULT 'PROCESSING',
  result_json LONGTEXT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (user_id,operation_path,idempotency_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Idempotency for payment close operations';

CREATE TABLE IF NOT EXISTS checkout_refund_intent (
  refund_id CHAR(36) NOT NULL,
  attempt_id CHAR(36) NOT NULL,
  payment_group_id CHAR(36) NOT NULL,
  user_id BIGINT NOT NULL,
  business_key VARCHAR(128) NOT NULL,
  amount_fee BIGINT NOT NULL,
  currency CHAR(3) NOT NULL DEFAULT 'CNY',
  status VARCHAR(24) NOT NULL DEFAULT 'PROCESSING',
  provider_refund_id VARCHAR(128) NULL,
  failure_reason VARCHAR(512) NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (refund_id),
  UNIQUE KEY uk_checkout_refund_attempt (attempt_id),
  UNIQUE KEY uk_checkout_refund_business (business_key),
  KEY idx_checkout_refund_status (status, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Recoverable idempotent refunds for late or exceptional payment';

CREATE TABLE IF NOT EXISTS checkout_payment_event (
  event_id VARCHAR(128) NOT NULL,
  event_type VARCHAR(16) NOT NULL,
  business_key VARCHAR(160) NOT NULL,
  operation_path VARCHAR(255) NOT NULL,
  idempotency_key VARCHAR(128) NOT NULL,
  request_digest CHAR(64) NOT NULL,
  status VARCHAR(24) NOT NULL DEFAULT 'PROCESSING',
  result_json LONGTEXT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (event_id),
  UNIQUE KEY uk_checkout_payment_event_business (event_type,business_key),
  UNIQUE KEY uk_checkout_payment_event_key (event_type,operation_path,idempotency_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Idempotency ledger for normalized payment/refund events';

CREATE TABLE IF NOT EXISTS checkout_inside_nonce (
  nonce VARCHAR(128) NOT NULL,
  expires_at_epoch_ms BIGINT NOT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (nonce),
  KEY idx_checkout_inside_nonce_expiry (expires_at_epoch_ms)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Replay protection for signed internal payment events';
