-- Target database: mall4cloud_user. Repeat-safe additive points ledger foundation.
-- No historical balances or rewards are fabricated by this migration.
USE mall4cloud_user;

CREATE TABLE IF NOT EXISTS morrow_points_account (
  user_id BIGINT UNSIGNED NOT NULL,
  ledger_balance BIGINT NOT NULL DEFAULT 0 COMMENT 'Auditable balance; may be negative after reward reversal',
  available_points BIGINT NOT NULL DEFAULT 0,
  reserved_points BIGINT NOT NULL DEFAULT 0,
  version INT UNSIGNED NOT NULL DEFAULT 1,
  updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (user_id),
  CONSTRAINT chk_morrow_points_available CHECK (available_points >= 0),
  CONSTRAINT chk_morrow_points_reserved CHECK (reserved_points >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Consumer points account projection';

CREATE TABLE IF NOT EXISTS morrow_points_batch (
  batch_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NOT NULL,
  grant_type VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  granted_points BIGINT NOT NULL,
  available_points BIGINT NOT NULL,
  reserved_points BIGINT NOT NULL DEFAULT 0,
  consumed_points BIGINT NOT NULL DEFAULT 0,
  expires_at DATETIME(3) NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (batch_id),
  UNIQUE KEY uk_morrow_points_batch_source (user_id,grant_type,business_key),
  KEY idx_morrow_points_batch_expiry (user_id,expires_at,batch_id),
  CONSTRAINT chk_morrow_points_batch_amount CHECK (granted_points > 0 AND available_points >= 0 AND reserved_points >= 0 AND consumed_points >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Points grants with original expiry and FEFO allocation';

CREATE TABLE IF NOT EXISTS morrow_points_ledger (
  ledger_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NOT NULL,
  batch_id BIGINT UNSIGNED NULL,
  entry_type VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  delta BIGINT NOT NULL,
  balance_after BIGINT NOT NULL,
  batch_expires_at DATETIME(3) NULL,
  remark VARCHAR(500) NOT NULL DEFAULT '',
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (ledger_id),
  UNIQUE KEY uk_morrow_points_ledger_business (business_key),
  KEY idx_morrow_points_ledger_user_time (user_id,created_at,ledger_id),
  KEY idx_morrow_points_ledger_batch (batch_id,ledger_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Append-only points accounting facts';

CREATE TABLE IF NOT EXISTS morrow_points_sign_in (
  sign_in_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NOT NULL,
  beijing_date DATE NOT NULL,
  idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  consecutive_days INT UNSIGNED NOT NULL,
  reward_points INT UNSIGNED NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (sign_in_id),
  UNIQUE KEY uk_morrow_points_sign_date (user_id,beijing_date),
  UNIQUE KEY uk_morrow_points_sign_idem (user_id,idempotency_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Beijing-calendar daily sign-in idempotency facts';

CREATE TABLE IF NOT EXISTS morrow_points_reservation (
  reservation_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NOT NULL,
  business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  points BIGINT NOT NULL,
  points_fee BIGINT NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'RESERVED, CONSUMED, RELEASED',
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (reservation_id),
  UNIQUE KEY uk_morrow_points_reservation_business (business_key),
  UNIQUE KEY uk_morrow_points_reservation_group (user_id,payment_group_id),
  KEY idx_morrow_points_reservation_state (status,updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Idempotent checkout points reservation state';

CREATE TABLE IF NOT EXISTS morrow_points_reservation_batch (
  reservation_id BIGINT UNSIGNED NOT NULL,
  batch_id BIGINT UNSIGNED NOT NULL,
  order_item_id BIGINT UNSIGNED NOT NULL,
  points BIGINT NOT NULL,
  PRIMARY KEY (reservation_id,batch_id,order_item_id),
  KEY idx_morrow_points_reservation_batch_batch (batch_id,reservation_id,order_item_id),
  KEY idx_morrow_points_reservation_batch_item (order_item_id,reservation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='FEFO grant lots reserved per persisted order item';

CREATE TABLE IF NOT EXISTS morrow_points_expiry_notice_outbox (
  outbox_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id BIGINT UNSIGNED NOT NULL,
  batch_id BIGINT UNSIGNED NOT NULL,
  notice_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  points BIGINT NOT NULL,
  expires_at DATETIME(3) NOT NULL,
  notify_at DATETIME(3) NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING, SENT',
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (outbox_id),
  UNIQUE KEY uk_morrow_points_expiry_notice (notice_key),
  KEY idx_morrow_points_expiry_notice_pending (status,notify_at,outbox_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Reliable event for points expiring within three days';

CREATE TABLE IF NOT EXISTS morrow_points_review_reward (
  order_item_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  review_id BIGINT UNSIGNED NOT NULL,
  business_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (order_item_id),
  UNIQUE KEY uk_morrow_points_review_reward_business (business_key),
  KEY idx_morrow_points_review_reward_user (user_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Exactly one approved main-review reward per order item';

CREATE TABLE IF NOT EXISTS morrow_points_adjust_operation (
  operation_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  business_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  actor_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (operation_key),
  UNIQUE KEY uk_morrow_points_adjust_business (business_key),
  KEY idx_morrow_points_adjust_actor (actor_id,user_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Request digest for exact platform adjustment replay';

-- Coupon definitions and consumer instances belong to the multishop service database.
USE mall4cloud_multishop;

CREATE TABLE IF NOT EXISTS morrow_marketing_coupon (
  coupon_id BIGINT UNSIGNED NOT NULL,
  owner_scope VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SHOP or PLATFORM',
  shop_id BIGINT UNSIGNED NULL,
  name VARCHAR(100) NOT NULL,
  threshold_fee BIGINT NOT NULL,
  discount_fee BIGINT NOT NULL,
  total_quantity INT UNSIGNED NOT NULL,
  claimed_quantity INT UNSIGNED NOT NULL DEFAULT 0,
  per_user_limit INT UNSIGNED NOT NULL,
  starts_at DATETIME(3) NOT NULL,
  expires_at DATETIME(3) NOT NULL,
  eligible_spu_ids_json JSON NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT,SCHEDULED,ACTIVE,ENDED,DISABLED',
  version INT UNSIGNED NOT NULL DEFAULT 1,
  created_by BIGINT UNSIGNED NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (coupon_id),
  KEY idx_morrow_coupon_public (status,starts_at,expires_at,coupon_id),
  KEY idx_morrow_coupon_shop (shop_id,status,coupon_id),
  CONSTRAINT chk_morrow_coupon_scope CHECK ((owner_scope='PLATFORM' AND shop_id IS NULL) OR (owner_scope='SHOP' AND shop_id IS NOT NULL)),
  CONSTRAINT chk_morrow_coupon_amount CHECK (threshold_fee>=0 AND discount_fee>0 AND total_quantity>0 AND per_user_limit>0 AND expires_at>starts_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Versioned coupon offer definitions';

CREATE TABLE IF NOT EXISTS morrow_marketing_coupon_instance (
  coupon_instance_id BIGINT UNSIGNED NOT NULL,
  coupon_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  claim_idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  coupon_snapshot_json JSON NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'AVAILABLE' COMMENT 'AVAILABLE,RESERVED,USED,EXPIRED',
  reserved_trade_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NULL,
  used_at DATETIME(3) NULL,
  version INT UNSIGNED NOT NULL DEFAULT 1,
  claimed_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (coupon_instance_id),
  UNIQUE KEY uk_morrow_coupon_claim_once (user_id,claim_idempotency_key),
  KEY idx_morrow_coupon_instance_owner (user_id,status,claimed_at,coupon_instance_id),
  KEY idx_morrow_coupon_instance_offer (coupon_id,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Immutable consumer coupon terms and current state';

CREATE TABLE IF NOT EXISTS morrow_marketing_coupon_reservation (
  reservation_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  coupon_instance_id BIGINT UNSIGNED NOT NULL,
  discount_fee BIGINT NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'RESERVED,USED,RELEASED,RETURNED',
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (reservation_id),
  UNIQUE KEY uk_morrow_coupon_reservation_business (business_key),
  UNIQUE KEY uk_morrow_coupon_reservation_group_instance (payment_group_id,coupon_instance_id),
  KEY idx_morrow_coupon_reservation_owner (user_id,payment_group_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Idempotent coupon reservation for checkout/payment lifecycle';

CREATE TABLE IF NOT EXISTS morrow_marketing_coupon_ledger (
  ledger_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  event_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  coupon_instance_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  entry_type VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'CLAIM,RESERVE,USE,RELEASE,EXPIRE,RETURN',
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (ledger_id),
  UNIQUE KEY uk_morrow_coupon_ledger_event (event_key),
  KEY idx_morrow_coupon_ledger_instance (coupon_instance_id,ledger_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Append-only coupon lifecycle audit';

CREATE TABLE IF NOT EXISTS morrow_marketing_idempotent_operation (
  operation_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  action VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  resource_id BIGINT UNSIGNED NOT NULL,
  actor_id BIGINT UNSIGNED NULL,
  request_json JSON NOT NULL,
  response_json JSON NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (operation_id),
  UNIQUE KEY uk_morrow_marketing_operation_key (business_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Idempotent management and rights lifecycle operations';

CREATE TABLE IF NOT EXISTS morrow_marketing_activity (
  activity_id BIGINT UNSIGNED NOT NULL,
  owner_scope VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SHOP or PLATFORM',
  shop_id BIGINT UNSIGNED NULL,
  name VARCHAR(100) NOT NULL,
  banner_file_id BIGINT UNSIGNED NOT NULL,
  starts_at DATETIME(3) NOT NULL,
  ends_at DATETIME(3) NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT,SCHEDULED,ACTIVE,ENDED,DISABLED',
  version INT UNSIGNED NOT NULL DEFAULT 1,
  created_by BIGINT UNSIGNED NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (activity_id),
  KEY idx_morrow_activity_public (status,starts_at,ends_at,activity_id),
  KEY idx_morrow_activity_shop (shop_id,status,activity_id),
  CONSTRAINT chk_morrow_activity_scope CHECK ((owner_scope='PLATFORM' AND shop_id IS NULL) OR (owner_scope='SHOP' AND shop_id IS NOT NULL)),
  CONSTRAINT chk_morrow_activity_time CHECK (ends_at>starts_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Versioned flash activity definitions';

CREATE TABLE IF NOT EXISTS morrow_marketing_activity_sku (
  activity_id BIGINT UNSIGNED NOT NULL,
  sku_id BIGINT UNSIGNED NOT NULL,
  activity_price_fee BIGINT NOT NULL,
  activity_stock INT UNSIGNED NOT NULL,
  reserved_stock INT UNSIGNED NOT NULL DEFAULT 0,
  sold_stock INT UNSIGNED NOT NULL DEFAULT 0,
  per_user_limit INT UNSIGNED NOT NULL,
  version INT UNSIGNED NOT NULL DEFAULT 1,
  PRIMARY KEY (activity_id,sku_id),
  KEY idx_morrow_activity_sku_lookup (sku_id,activity_id),
  CONSTRAINT chk_morrow_activity_sku_amount CHECK (activity_price_fee>=0 AND per_user_limit>0 AND activity_stock>=reserved_stock+sold_stock)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Activity SKU stock and per-user purchase limits';

CREATE TABLE IF NOT EXISTS morrow_marketing_activity_user_quota (
  activity_id BIGINT UNSIGNED NOT NULL,
  sku_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  reserved_quantity INT UNSIGNED NOT NULL DEFAULT 0,
  purchased_quantity INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (activity_id,sku_id,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Atomic per-consumer activity quota';

CREATE TABLE IF NOT EXISTS morrow_marketing_activity_reservation (
  reservation_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  activity_id BIGINT UNSIGNED NOT NULL,
  sku_id BIGINT UNSIGNED NOT NULL,
  quantity INT UNSIGNED NOT NULL,
  unit_price_fee BIGINT NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'RESERVED,USED,RELEASED',
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (reservation_id),
  UNIQUE KEY uk_morrow_activity_reservation_business (business_key),
  UNIQUE KEY uk_morrow_activity_reservation_group_sku (payment_group_id,activity_id,sku_id),
  KEY idx_morrow_activity_reservation_user (user_id,activity_id,sku_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Activity reservation with immutable evaluated price';

-- Order owns the immutable per-item rights split used by refund/after-sale accounting.
USE mall4cloud_order;

CREATE TABLE IF NOT EXISTS order_item_marketing_allocation (
  order_item_id BIGINT UNSIGNED NOT NULL,
  order_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT UNSIGNED NOT NULL,
  shop_id BIGINT UNSIGNED NOT NULL,
  quote_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  goods_fee BIGINT NOT NULL,
  shop_coupon_fee BIGINT NOT NULL DEFAULT 0,
  platform_coupon_fee BIGINT NOT NULL DEFAULT 0,
  points_fee BIGINT NOT NULL DEFAULT 0,
  paid_goods_fee BIGINT NOT NULL,
  shop_coupon_instance_id BIGINT UNSIGNED NULL,
  platform_coupon_instance_id BIGINT UNSIGNED NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (order_item_id),
  KEY idx_order_item_marketing_order (order_id,order_item_id),
  KEY idx_order_item_marketing_user (user_id,order_id,order_item_id),
  CONSTRAINT chk_order_item_marketing_amount CHECK (goods_fee>=0 AND shop_coupon_fee>=0 AND platform_coupon_fee>=0 AND points_fee>=0 AND paid_goods_fee>=0 AND goods_fee=shop_coupon_fee+platform_coupon_fee+points_fee+paid_goods_fee)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Immutable server-side coupon and points allocation per order item';
