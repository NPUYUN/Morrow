-- Add first-class employee enabled state and a per-business-scope serialization row.
-- Existing employee rows remain enabled; account sessions still use auth_account.status.
USE mall4cloud_multishop;
SET @has_shop_user_status := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='shop_user' AND column_name='status'
);
SET @ddl := IF(@has_shop_user_status=0,
  'ALTER TABLE shop_user ADD COLUMN status TINYINT NOT NULL DEFAULT 1 COMMENT ''1 enabled, 0 disabled''',
  'SELECT ''shop_user.status already exists'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

USE mall4cloud_platform;
SET @has_sys_user_status := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='sys_user' AND column_name='status'
);
SET @ddl := IF(@has_sys_user_status=0,
  'ALTER TABLE sys_user ADD COLUMN status TINYINT NOT NULL DEFAULT 1 COMMENT ''1 enabled, 0 disabled''',
  'SELECT ''sys_user.status already exists'' AS migration_status');
PREPARE morrow_stmt FROM @ddl; EXECUTE morrow_stmt; DEALLOCATE PREPARE morrow_stmt;

USE mall4cloud_auth;
CREATE TABLE IF NOT EXISTS auth_admin_scope_guard (
  sys_type TINYINT NOT NULL COMMENT '1 merchant, 2 platform',
  tenant_scope BIGINT NOT NULL DEFAULT 0 COMMENT 'merchant shop id; 0 for platform scope',
  lock_version BIGINT NOT NULL DEFAULT 1,
  update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (sys_type, tenant_scope)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Serializes last-admin changes across auth and RBAC transactions';
