-- Additive, repeat-safe migration for inventory versioning, reservation fencing and merchant stock operations.
-- Before first apply, verify the preflight query returns no duplicate sku_id values.
USE mall4cloud_product;

SELECT sku_id, COUNT(*) AS duplicate_count
FROM sku_stock GROUP BY sku_id HAVING COUNT(*) > 1;

SET @has_inventory_version := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='sku_stock' AND column_name='version'
);
SET @ddl := IF(@has_inventory_version=0,
  'ALTER TABLE sku_stock ADD COLUMN version INT NOT NULL DEFAULT 1 COMMENT ''Optimistic stock version'' AFTER stock',
  'SELECT ''sku_stock.version already present'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

SET @has_sku_unique := (
  SELECT COUNT(*) FROM information_schema.statistics
  WHERE table_schema=DATABASE() AND table_name='sku_stock' AND index_name='uk_sku_stock_sku_id'
);
SET @ddl := IF(@has_sku_unique=0,
  'ALTER TABLE sku_stock ADD UNIQUE KEY uk_sku_stock_sku_id (sku_id)',
  'SELECT ''sku_stock unique key already present'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

CREATE TABLE IF NOT EXISTS sku_stock_lock_batch (
  order_id BIGINT NOT NULL COMMENT 'Order reservation idempotency key',
  payload_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin DEFAULT NULL,
  status TINYINT NOT NULL DEFAULT 0 COMMENT '-1 released, 0 pending, 1 consumed, 2 terminal without reservation',
  create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (order_id),
  KEY idx_stock_lock_batch_status (status, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Order-level idempotency fence for stock reservations';

CREATE TABLE IF NOT EXISTS inventory_ledger (
  entry_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  sku_id BIGINT NOT NULL,
  business_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  kind VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  actual_delta INT NOT NULL,
  reserved_delta INT NOT NULL,
  actual_after INT UNSIGNED NOT NULL,
  reserved_after INT UNSIGNED NOT NULL,
  actor_user_id BIGINT DEFAULT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  reason VARCHAR(500) NOT NULL DEFAULT '',
  PRIMARY KEY (entry_id),
  UNIQUE KEY uk_inventory_event (sku_id, business_id, kind),
  KEY idx_inventory_ledger_sku (sku_id, entry_id),
  KEY idx_inventory_ledger_created (created_at, entry_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Append-only SKU inventory ledger';

CREATE TABLE IF NOT EXISTS inventory_adjustment_idempotency (
  shop_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PROCESSING',
  result_json LONGTEXT DEFAULT NULL,
  create_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  update_time DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (shop_id, user_id, idempotency_key),
  KEY idx_inventory_adjustment_expiry (status, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Merchant inventory adjustment idempotency';

USE mall4cloud_rbac;

INSERT INTO menu(menu_id,parent_id,biz_type,path,component,hidden,name,title,seq)
VALUES(39001,141,1,'inventory','product/inventory',0,'inventory','库存台账',6)
ON DUPLICATE KEY UPDATE parent_id=VALUES(parent_id),biz_type=VALUES(biz_type),
  path=VALUES(path),component=VALUES(component),hidden=VALUES(hidden),name=VALUES(name),title=VALUES(title),seq=VALUES(seq);

INSERT INTO menu_permission(menu_permission_id,menu_id,biz_type,permission,name,uri,method)
VALUES
  (39001,39001,1,'inventory:read','查询库存台账','/m/inventory/**',1),
  (39002,39001,1,'inventory:adjust','库存补充盘点','/m/inventory/adjustments',2),
  (39004,175,2,'product:product:platformPage','平台商品查询','/admin/spu/platform_page',1)
ON DUPLICATE KEY UPDATE menu_id=VALUES(menu_id),name=VALUES(name),uri=VALUES(uri),method=VALUES(method);

INSERT INTO menu_permission(menu_permission_id,menu_id,biz_type,permission,name,uri,method)
VALUES
  (39011,152,1,'product:product:read','查看本店商品','/admin/spu',1),
  (39012,152,1,'product:product:page','查询本店商品','/admin/spu/page',1),
  (39013,152,1,'product:product:updateData','更新本店商品信息','/admin/spu/update_spu_data',3),
  (39014,139,1,'product:category:read','查询分类','/admin/category',1),
  (39015,139,1,'product:category:platformRead','查询平台分类','/admin/category/platform_categories',1),
  (39016,139,1,'product:category:shopRead','查询店铺分类','/admin/category/shop_categories',1),
  (39017,139,1,'product:category:childRead','查询下级分类','/admin/category/get_list_by_parent_id',1),
  (39018,137,1,'product:attr:read','查询店铺属性','/admin/attr/**',1),
  (39019,152,1,'product:brand:read','按分类查询品牌','/admin/brand/get_brand_by_category_id',1),
  (39020,175,2,'product:product:page','查询平台商品','/admin/spu/page',1),
  (39023,162,2,'product:category:read','查询平台分类','/admin/category/**',1),
  (39024,160,2,'product:attr:read','查询平台属性','/admin/attr/**',1),
  (39025,161,2,'product:brand:read','查询平台品牌','/platform/brand/**',1),
  (39026,161,2,'product:brand:status','更新平台品牌状态','/platform/brand/update_brand_status',3)
ON DUPLICATE KEY UPDATE menu_id=VALUES(menu_id),name=VALUES(name),uri=VALUES(uri),method=VALUES(method);

UPDATE menu_permission SET method=4
WHERE biz_type=2 AND permission='product:brand:delete' AND uri='/platform/brand';

-- Platform product actions use their dedicated review/offline routes. Merchant CRUD
-- is unavailable to platform accounts even when old role mappings still exist.
DELETE rm FROM role_menu rm
JOIN menu_permission mp ON mp.menu_permission_id=rm.menu_permission_id
WHERE mp.biz_type=2 AND mp.method IN (2,3,4)
  AND (mp.uri='/admin/spu' OR mp.uri LIKE '/admin/spu/%');
DELETE FROM menu_permission
WHERE biz_type=2 AND method IN (2,3,4)
  AND (uri='/admin/spu' OR uri LIKE '/admin/spu/%');

-- The local integration merchant receives explicit test permissions; production roles remain assigned by RBAC.
INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT 39001,mp.menu_id,mp.menu_permission_id
FROM role r JOIN menu_permission mp ON mp.biz_type=1
WHERE r.role_id=39001 AND r.biz_type=1 AND r.tenant_id IS NOT NULL
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);
