USE mall4cloud_order;
ALTER TABLE order_settlement_snapshot ADD COLUMN freight_basis_json JSON NULL;

CREATE TABLE IF NOT EXISTS order_replacement_settlement_snapshot (
  snapshot_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  order_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT NOT NULL,
  shop_id BIGINT NOT NULL,
  quote_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  goods_fee BIGINT NOT NULL,
  discount_fee BIGINT NOT NULL,
  points_fee BIGINT NOT NULL,
  freight_fee BIGINT NOT NULL,
  payable_fee BIGINT NOT NULL,
  source VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  freight_basis_json JSON NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uq_replacement_order_quote (order_id, quote_id),
  KEY idx_replacement_order_user (order_id,user_id,snapshot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
