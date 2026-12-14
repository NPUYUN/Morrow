-- Additive R09 accounting facts. Do not replay or alter historical point grants.
USE mall4cloud_user;

CREATE TABLE IF NOT EXISTS morrow_points_refund_operation (
  business_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  refund_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
  returned_points BIGINT NOT NULL DEFAULT 0,
  expired_points BIGINT NOT NULL DEFAULT 0,
  reversed_reward_points BIGINT NOT NULL DEFAULT 0,
  reward_debit_points BIGINT NOT NULL DEFAULT 0,
  expired_reward_points BIGINT NOT NULL DEFAULT 0,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (business_key),
  UNIQUE KEY uk_points_refund_id (refund_id),
  KEY idx_points_refund_owner (user_id,payment_group_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Immutable refund request digest and committed compensation result';

CREATE TABLE IF NOT EXISTS morrow_points_refund_group (
  user_id BIGINT UNSIGNED NOT NULL,
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  original_paid_goods_fee BIGINT NOT NULL,
  refunded_goods_fee BIGINT NOT NULL DEFAULT 0,
  reversed_reward_points BIGINT NOT NULL DEFAULT 0,
  expired_reward_points BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id,payment_group_id),
  CONSTRAINT chk_points_refund_group_fee CHECK (original_paid_goods_fee>=0 AND refunded_goods_fee>=0 AND refunded_goods_fee<=original_paid_goods_fee),
  CONSTRAINT chk_points_refund_group_reward CHECK (reversed_reward_points>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Monotonic payment-group refund and reward reversal watermarks';

CREATE TABLE IF NOT EXISTS morrow_points_refund_batch (
  reservation_id BIGINT UNSIGNED NOT NULL,
  batch_id BIGINT UNSIGNED NOT NULL,
  order_item_id BIGINT UNSIGNED NOT NULL,
  refunded_points BIGINT NOT NULL DEFAULT 0,
  PRIMARY KEY (reservation_id,batch_id,order_item_id),
  CONSTRAINT chk_points_refund_batch_amount CHECK (refunded_points>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Cumulative returned points per original consumed FEFO allocation';
