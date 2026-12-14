-- Merchant order reads use the primary MySQL order rows; this migration adds only
-- the persisted carrier configuration, shipping result and request idempotency.
USE mall4cloud_order;

UPDATE `order` SET version = 1 WHERE version IS NULL;
ALTER TABLE `order` MODIFY COLUMN version INT NOT NULL DEFAULT 1 COMMENT '订单版本号，每次成功状态变更递增';

CREATE TABLE IF NOT EXISTS logistics_carrier (
  carrier_code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  name VARCHAR(100) NOT NULL,
  tracking_pattern VARCHAR(200) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  enabled TINYINT(1) NOT NULL DEFAULT 0,
  mode VARCHAR(4) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '仅 TEST 或 LIVE；由运维配置',
  create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (carrier_code),
  KEY idx_logistics_carrier_enabled (enabled, carrier_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='受控承运商与运单校验配置；不预置演示承运商';

CREATE TABLE IF NOT EXISTS order_shipment (
  order_id BIGINT UNSIGNED NOT NULL,
  shop_id BIGINT NOT NULL,
  carrier_code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  carrier_name VARCHAR(100) NOT NULL,
  tracking_number VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  mode VARCHAR(4) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '发货记录创建时受控配置的 TEST/LIVE 模式',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (order_id),
  KEY idx_order_shipment_shop (shop_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='每个订单唯一的已提交发货记录';

CREATE TABLE IF NOT EXISTS order_shipping_idempotency (
  shop_id BIGINT NOT NULL,
  actor_user_id BIGINT NOT NULL,
  idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PROCESSING',
  result_json LONGTEXT DEFAULT NULL COMMENT '成功后保存的可恢复OrderDetail投影',
  create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (shop_id, actor_user_id, idempotency_key),
  KEY idx_order_shipping_idempotency_status (status, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='商家发货请求幂等与响应恢复';

SET @has_merchant_order_page_idx := (
  SELECT COUNT(*) FROM information_schema.statistics
  WHERE table_schema=DATABASE() AND table_name='order' AND index_name='idx_order_shop_status_created'
);
SET @ddl := IF(@has_merchant_order_page_idx=0,
  'ALTER TABLE `order` ADD KEY idx_order_shop_status_created (shop_id,status,delete_status,create_time,order_id)',
  'SELECT ''idx_order_shop_status_created already exists'' AS migration_status');
PREPARE morrow_order_stmt FROM @ddl; EXECUTE morrow_order_stmt; DEALLOCATE PREPARE morrow_order_stmt;

SET @has_order_addr_idx := (
  SELECT COUNT(*) FROM information_schema.statistics
  WHERE table_schema=DATABASE() AND table_name='order' AND index_name='idx_order_addr_shop'
);
SET @ddl := IF(@has_order_addr_idx=0,
  'ALTER TABLE `order` ADD KEY idx_order_addr_shop (order_addr_id,shop_id,delete_status)',
  'SELECT ''idx_order_addr_shop already exists'' AS migration_status');
PREPARE morrow_order_stmt FROM @ddl; EXECUTE morrow_order_stmt; DEALLOCATE PREPARE morrow_order_stmt;
