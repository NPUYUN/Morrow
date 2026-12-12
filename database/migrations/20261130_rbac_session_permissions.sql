-- Canonical v1 merchant order and role permissions. Existing role grants are
-- copied before their legacy aliases are removed.
USE mall4cloud_rbac;
START TRANSACTION;

INSERT INTO menu_permission(menu_id,biz_type,permission,name,uri,method)
VALUES
  (148,1,'order:read','查看订单','/m/order/**',1),
  (148,1,'order:ship','订单发货','/m/order/delivery',2),
  (134,1,'adm-role:read','读取角色管理','/role',1),
  (134,1,'adm-role:write','编辑角色','/role',2),
  (134,1,'adm-role:delete','删除角色','/role',4),
  (134,1,'role:read','读取可分配角色','/role/list',1),
  (157,2,'adm-role:read','读取角色管理','/role',1),
  (157,2,'adm-role:write','编辑角色','/role',2),
  (157,2,'adm-role:delete','删除角色','/role',4),
  (157,2,'role:read','读取可分配角色','/role/list',1)
ON DUPLICATE KEY UPDATE menu_id=VALUES(menu_id),name=VALUES(name),uri=VALUES(uri),method=VALUES(method);

INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT rm.role_id, canonical.menu_id, canonical.menu_permission_id
FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id
JOIN menu_permission canonical ON canonical.biz_type=legacy.biz_type
  AND canonical.permission=CASE legacy.permission
    WHEN 'admin:order:info' THEN 'order:read'
    WHEN 'admin:order:delivery' THEN 'order:ship'
    WHEN 'admin:role:save' THEN 'adm-role:write'
    WHEN 'admin:role:update' THEN 'adm-role:write'
    WHEN 'admin:role:delete' THEN 'adm-role:delete'
    WHEN 'system:role:save' THEN 'adm-role:write'
    WHEN 'system:role:update' THEN 'adm-role:write'
    WHEN 'system:role:delete' THEN 'adm-role:delete'
  END
WHERE legacy.permission IN ('admin:order:info','admin:order:delivery','admin:role:save',
                            'admin:role:update','admin:role:delete','system:role:save',
                            'system:role:update','system:role:delete')
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);

-- Existing role managers retain both management-page visibility and the role
-- picker grant after the older per-action permission codes are retired.
INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT DISTINCT rm.role_id, canonical.menu_id, canonical.menu_permission_id
FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id
JOIN menu_permission canonical ON canonical.biz_type=legacy.biz_type
  AND canonical.permission IN ('adm-role:read','role:read')
WHERE legacy.permission IN ('admin:role:save','admin:role:update','admin:role:delete',
                            'system:role:save','system:role:update','system:role:delete')
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);

DELETE rm FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id
WHERE legacy.permission IN ('admin:order:info','admin:order:delivery','admin:role:save',
                            'admin:role:update','admin:role:delete','system:role:save',
                            'system:role:update','system:role:delete');
DELETE FROM menu_permission
WHERE permission IN ('admin:order:info','admin:order:delivery','admin:role:save',
                     'admin:role:update','admin:role:delete','system:role:save',
                     'system:role:update','system:role:delete');

COMMIT;

USE mall4cloud_rbac;
SET @has_menu_status := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='menu' AND column_name='status'
);
SET @ddl := IF(@has_menu_status=0,
  'ALTER TABLE menu ADD COLUMN status TINYINT NOT NULL DEFAULT 1 COMMENT ''Menu enabled status''',
  'SELECT ''menu.status already exists'' AS migration_status');
PREPARE morrow_rbac_stmt FROM @ddl; EXECUTE morrow_rbac_stmt; DEALLOCATE PREPARE morrow_rbac_stmt;

SET @has_menu_version := (
  SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='menu' AND column_name='version'
);
SET @ddl := IF(@has_menu_version=0,
  'ALTER TABLE menu ADD COLUMN version INT NOT NULL DEFAULT 1 COMMENT ''Menu permission-session projection version''',
  'SELECT ''menu.version already exists'' AS migration_status');
PREPARE morrow_rbac_stmt FROM @ddl; EXECUTE morrow_rbac_stmt; DEALLOCATE PREPARE morrow_rbac_stmt;

CREATE TABLE IF NOT EXISTS user_permission_version (
  sys_type TINYINT NOT NULL,
  tenant_scope BIGINT NOT NULL DEFAULT 0 COMMENT '0 represents platform/null tenant scope',
  user_id BIGINT NOT NULL,
  permission_version INT NOT NULL DEFAULT 1,
  update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY(sys_type,tenant_scope,user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Monotonic permission session version by business identity';
