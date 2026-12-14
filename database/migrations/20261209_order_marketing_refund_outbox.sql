USE mall4cloud_order;

-- Marks the actual paid marketing workflow, independently of the current feature switch.
CREATE TABLE IF NOT EXISTS order_marketing_paid_state (
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  original_paid_goods_fee BIGINT NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (payment_group_id),
  CONSTRAINT chk_marketing_paid_goods CHECK (original_paid_goods_fee >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS order_marketing_refund_outbox (
  outbox_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  refund_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  payload_json JSON NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
  result_json JSON NULL,
  attempts INT UNSIGNED NOT NULL DEFAULT 0,
  last_error_code VARCHAR(64) NULL,
  next_attempt_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (outbox_id),
  UNIQUE KEY uk_marketing_refund_business (business_key),
  UNIQUE KEY uk_marketing_refund_id (refund_id),
  KEY idx_marketing_refund_due (status,next_attempt_at,outbox_id),
  KEY idx_marketing_refund_group (payment_group_id,outbox_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
