-- Additive merchant aftersale, immutable refund authorization and recovery records.
-- No historical policy evidence is inferred or backfilled.
USE mall4cloud_order;

SET @has_rejection_reason := (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_aftersale' AND column_name='rejection_reason');
SET @ddl := IF(@has_rejection_reason=0,'ALTER TABLE order_aftersale ADD COLUMN rejection_reason VARCHAR(500) NULL AFTER review_deadline','SELECT ''rejection_reason already exists'' AS migration_status');
PREPARE morrow_after_stmt FROM @ddl; EXECUTE morrow_after_stmt; DEALLOCATE PREPARE morrow_after_stmt;
SET @has_shop_page_idx := (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order_aftersale' AND index_name='idx_order_aftersale_shop_page');
SET @ddl := IF(@has_shop_page_idx=0,'ALTER TABLE order_aftersale ADD KEY idx_order_aftersale_shop_page (shop_id,create_time,aftersale_id)','SELECT ''idx_order_aftersale_shop_page already exists'' AS migration_status');
PREPARE morrow_after_stmt FROM @ddl; EXECUTE morrow_after_stmt; DEALLOCATE PREPARE morrow_after_stmt;
SET @has_review_deadline_idx := (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order_aftersale' AND index_name='idx_order_aftersale_review_deadline');
SET @ddl := IF(@has_review_deadline_idx=0,'ALTER TABLE order_aftersale ADD KEY idx_order_aftersale_review_deadline (status,review_deadline,aftersale_id)','SELECT ''idx_order_aftersale_review_deadline already exists'' AS migration_status');
PREPARE morrow_after_stmt FROM @ddl; EXECUTE morrow_after_stmt; DEALLOCATE PREPARE morrow_after_stmt;
SET @has_refund_id := (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_aftersale' AND column_name='refund_id');
SET @ddl := IF(@has_refund_id=0,'ALTER TABLE order_aftersale ADD COLUMN refund_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER rejection_reason','SELECT ''refund_id already exists'' AS migration_status');
PREPARE morrow_after_stmt FROM @ddl; EXECUTE morrow_after_stmt; DEALLOCATE PREPARE morrow_after_stmt;
SET @has_authorization_id := (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_aftersale' AND column_name='refund_authorization_id');
SET @ddl := IF(@has_authorization_id=0,'ALTER TABLE order_aftersale ADD COLUMN refund_authorization_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER refund_id','SELECT ''refund_authorization_id already exists'' AS migration_status');
PREPARE morrow_after_stmt FROM @ddl; EXECUTE morrow_after_stmt; DEALLOCATE PREPARE morrow_after_stmt;

CREATE TABLE IF NOT EXISTS order_aftersale_fulfillment_guard (
  order_id BIGINT UNSIGNED NOT NULL,
  update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Serializes merchant shipment and refund/return decisions per order';

CREATE TABLE IF NOT EXISTS order_aftersale_return (
  aftersale_id BIGINT UNSIGNED NOT NULL,
  return_address_json JSON NOT NULL,
  carrier_code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
  tracking_number VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NULL,
  shipment_mode VARCHAR(4) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT 'TEST or LIVE, copied from configured carrier',
  submitted_at DATETIME(3) NULL,
  inspection_received TINYINT(1) NULL,
  inspection_resellable TINYINT(1) NULL,
  inspection_json JSON NULL,
  inspected_at DATETIME(3) NULL,
  update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (aftersale_id),
  KEY idx_aftersale_return_tracking (carrier_code,tracking_number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Shop return-address snapshot, consumer shipment and merchant inspection';

CREATE TABLE IF NOT EXISTS order_aftersale_refund_authorization (
  authorization_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  business_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  aftersale_id BIGINT UNSIGNED NOT NULL,
  approval_version INT NOT NULL,
  order_id BIGINT UNSIGNED NOT NULL,
  user_id BIGINT NOT NULL,
  shop_id BIGINT NOT NULL,
  payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  payment_attempt_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  order_payable_fee BIGINT NOT NULL,
  refund_goods_fee BIGINT NOT NULL,
  refund_freight_fee BIGINT NOT NULL,
  amount_fee BIGINT NOT NULL,
  currency CHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  items_json JSON NOT NULL,
  source_snapshot_json JSON NOT NULL,
  authorized_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (authorization_id),
  UNIQUE KEY uk_order_aftersale_auth_business (business_key),
  UNIQUE KEY uk_order_aftersale_auth_after (aftersale_id),
  KEY idx_order_aftersale_auth_order (order_id,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Immutable order-side authorization; payment must re-read this record';

CREATE TABLE IF NOT EXISTS order_aftersale_refund_outbox (
  outbox_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  authorization_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  business_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING, PROCESSING, UNKNOWN, SENT',
  attempt_count INT NOT NULL DEFAULT 0,
  next_attempt_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  last_error_code VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (outbox_id),
  UNIQUE KEY uk_order_aftersale_outbox_auth (authorization_id),
  KEY idx_order_aftersale_outbox_work (status,next_attempt_at,outbox_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Reliable delivery of approved refund intent using a stable business key';

CREATE TABLE IF NOT EXISTS order_aftersale_refund_result_event (
  event_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  authorization_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  refund_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  event_version BIGINT NOT NULL DEFAULT 1,
  amount_fee BIGINT NOT NULL,
  currency CHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  occurred_at DATETIME(3) NOT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (event_id),
  KEY idx_order_aftersale_result_version (authorization_id,event_version,create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Idempotency ledger for authenticated payment refund results';

SET @has_result_version := (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='order_aftersale_refund_result_event' AND column_name='event_version');
SET @ddl := IF(@has_result_version=0,'ALTER TABLE order_aftersale_refund_result_event ADD COLUMN event_version BIGINT NOT NULL DEFAULT 1 AFTER status','SELECT ''event_version already exists'' AS migration_status');
PREPARE morrow_after_stmt FROM @ddl; EXECUTE morrow_after_stmt; DEALLOCATE PREPARE morrow_after_stmt;
SET @has_result_version_idx := (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='order_aftersale_refund_result_event' AND index_name='idx_order_aftersale_result_version');
SET @ddl := IF(@has_result_version_idx=0,'ALTER TABLE order_aftersale_refund_result_event ADD KEY idx_order_aftersale_result_version (authorization_id,event_version,create_time)','SELECT ''idx_order_aftersale_result_version already exists'' AS migration_status');
PREPARE morrow_after_stmt FROM @ddl; EXECUTE morrow_after_stmt; DEALLOCATE PREPARE morrow_after_stmt;

CREATE TABLE IF NOT EXISTS order_aftersale_restock_outbox (
  outbox_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  business_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  aftersale_id BIGINT UNSIGNED NOT NULL,
  order_item_id BIGINT UNSIGNED NOT NULL,
  shop_id BIGINT NOT NULL,
  sku_id BIGINT UNSIGNED NOT NULL,
  quantity INT NOT NULL,
  reason VARCHAR(200) NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
  attempt_count INT NOT NULL DEFAULT 0,
  next_attempt_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (outbox_id),
  UNIQUE KEY uk_aftersale_restock_business (business_id),
  KEY idx_aftersale_restock_work (status,next_attempt_at,outbox_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Exactly-once keyed stock restock intents after confirmed refund success';

USE mall4cloud_multishop;
CREATE TABLE IF NOT EXISTS shop_return_address (
  addr_id BIGINT UNSIGNED NOT NULL,
  shop_id BIGINT NOT NULL,
  version INT NOT NULL DEFAULT 1,
  consignee VARCHAR(100) NOT NULL,
  mobile VARCHAR(24) NOT NULL,
  province_id BIGINT UNSIGNED NOT NULL,
  city_id BIGINT UNSIGNED NOT NULL,
  area_id BIGINT UNSIGNED NOT NULL,
  province VARCHAR(30) NOT NULL,
  city VARCHAR(30) NOT NULL,
  area VARCHAR(30) NOT NULL,
  addr VARCHAR(100) NOT NULL,
  post_code VARCHAR(6) NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (addr_id),
  UNIQUE KEY uk_shop_return_address_shop (shop_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='One shop-owned return address, independent from consumer address quotas';

USE mall4cloud_product;
CREATE TABLE IF NOT EXISTS inventory_aftersale_restock_claim (
  business_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  shop_id BIGINT NOT NULL,
  sku_id BIGINT UNSIGNED NOT NULL,
  quantity INT NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PROCESSING',
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (business_id),
  KEY idx_inventory_aftersale_restock_shop (shop_id,sku_id,create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Exactly-once idempotency claim for trusted aftersale stock restock';

USE mall4cloud_leaf;
INSERT INTO leaf_alloc(biz_tag,max_id,step,description,random_step)
SELECT 'mall4cloud-shop-return-address',1,100,'shop_return_address.addr_id',10
WHERE NOT EXISTS (SELECT 1 FROM leaf_alloc WHERE biz_tag='mall4cloud-shop-return-address');
