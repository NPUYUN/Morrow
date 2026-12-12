-- Coupon compensation consumes trusted cumulative facts from the order service.
-- Original issued terms, expiry, claimed counts and grant quantities are unchanged.
USE mall4cloud_multishop;

CREATE TABLE IF NOT EXISTS morrow_marketing_coupon_refund_operation (
  business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  refund_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  response_json JSON NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (business_key),
  UNIQUE KEY uk_morrow_coupon_refund_event (refund_id),
  KEY idx_morrow_coupon_refund_owner (user_id,payment_group_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Idempotent confirmed-refund coupon compensation result';

CREATE TABLE IF NOT EXISTS morrow_marketing_coupon_refund_state (
  reservation_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  coupon_instance_id BIGINT UNSIGNED NOT NULL,
  original_covered_goods_fee BIGINT NOT NULL,
  refunded_covered_goods_fee BIGINT NOT NULL DEFAULT 0,
  all_covered_items_refunded BOOLEAN NOT NULL DEFAULT FALSE,
  returned_at DATETIME(3) NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (reservation_id),
  UNIQUE KEY uk_morrow_coupon_refund_group_instance (payment_group_id,coupon_instance_id),
  CONSTRAINT chk_morrow_coupon_refund_coverage CHECK (
    original_covered_goods_fee>0 AND refunded_covered_goods_fee>=0
    AND refunded_covered_goods_fee<=original_covered_goods_fee
    AND (all_covered_items_refunded=FALSE OR refunded_covered_goods_fee=original_covered_goods_fee)
  )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Monotonic refund coverage of each original used coupon reservation';
