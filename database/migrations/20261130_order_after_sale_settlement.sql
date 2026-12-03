-- Additive order-line settlement evidence and consumer after-sale reservation ledger.
-- Deliberately does not backfill legacy orders: no authoritative per-line payment allocation exists there.
USE mall4cloud_order;

CREATE TABLE IF NOT EXISTS order_settlement_snapshot (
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
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (order_id),
  KEY idx_order_settlement_quote (quote_id,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Immutable server checkout fee snapshot per child order';

CREATE TABLE IF NOT EXISTS order_item_settlement_snapshot (
  order_item_id BIGINT UNSIGNED NOT NULL,
  order_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT NOT NULL,
  shop_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  gross_goods_fee BIGINT NOT NULL,
  paid_goods_fee BIGINT NOT NULL,
  quote_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  source VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (order_item_id),
  KEY idx_order_item_settlement_order (order_id,user_id,order_item_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Server allocation of settled goods fee to order lines';

CREATE TABLE IF NOT EXISTS order_aftersale (
  aftersale_id BIGINT UNSIGNED NOT NULL,
  order_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT NOT NULL,
  shop_id BIGINT NOT NULL,
  status VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  type VARCHAR(20) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  reason_code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  description VARCHAR(500) NOT NULL DEFAULT '',
  refund_goods_fee BIGINT NOT NULL,
  refund_freight_fee BIGINT NOT NULL DEFAULT 0,
  version INT NOT NULL DEFAULT 1,
  file_reference_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NULL,
  review_deadline DATETIME(3) NOT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (aftersale_id),
  KEY idx_order_aftersale_user_page (user_id,create_time,aftersale_id),
  KEY idx_order_aftersale_order (order_id,user_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Consumer after-sale applications; pending requests reserve refund allowance';

CREATE TABLE IF NOT EXISTS order_aftersale_item (
  aftersale_id BIGINT UNSIGNED NOT NULL,
  order_id BIGINT UNSIGNED NOT NULL,
  order_item_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  refund_goods_fee BIGINT NOT NULL,
  PRIMARY KEY (aftersale_id,order_item_id),
  KEY idx_order_aftersale_item_line (order_item_id,user_id,aftersale_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='After-sale requested amounts per purchased order line';

CREATE TABLE IF NOT EXISTS order_aftersale_file (
  aftersale_id BIGINT UNSIGNED NOT NULL,
  file_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT NOT NULL,
  reference_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  content_type VARCHAR(100) NOT NULL,
  size BIGINT UNSIGNED NOT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (aftersale_id,file_id),
  KEY idx_order_aftersale_file_owner (user_id,aftersale_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Verified READY evidence file references for consumer after-sales';

CREATE TABLE IF NOT EXISTS order_item_refund_ledger (
  ledger_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  aftersale_id BIGINT UNSIGNED NOT NULL,
  order_id BIGINT UNSIGNED NOT NULL,
  order_item_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT NOT NULL,
  quantity INT NOT NULL,
  refund_goods_fee BIGINT NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'RESERVED, UNKNOWN, SUCCEEDED, FAILED, RELEASED',
  create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (ledger_id),
  UNIQUE KEY uk_order_item_refund_aftersale (aftersale_id,order_item_id),
  KEY idx_order_item_refund_line (order_item_id,user_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Per-line refund success ledger and pending/unknown reservations';

CREATE TABLE IF NOT EXISTS order_aftersale_event (
  event_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  aftersale_id BIGINT UNSIGNED NOT NULL,
  code VARCHAR(50) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  title VARCHAR(100) NOT NULL,
  content VARCHAR(500) NOT NULL DEFAULT '',
  actor_type VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (event_id),
  KEY idx_order_aftersale_event_timeline (aftersale_id,create_time,event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Append-only consumer after-sale timeline';
