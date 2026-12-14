-- Exact grants for menu/resource management. Route authorization is resolved by
-- method and endpoint in PermissionFeignController; these rows make grants
-- assignable and carry forward existing legacy role assignments.
USE mall4cloud_rbac;
START TRANSACTION;

INSERT INTO menu_permission(menu_id,biz_type,permission,name,uri,method)
SELECT seed.menu_id,seed.biz_type,seed.permission,seed.name,seed.uri,seed.method
FROM (
  SELECT 158 AS menu_id,2 AS biz_type,'p-menu:read' AS permission,'读取菜单' AS name,'/menu' AS uri,1 AS method
  UNION ALL SELECT 158,2,'p-menu:write','编辑菜单','/menu',2
  UNION ALL SELECT 158,2,'p-menu:delete','删除菜单','/menu',4
  UNION ALL SELECT 159,2,'p-resource:read','读取接口权限资源','/menu_permission',1
  UNION ALL SELECT 159,2,'p-resource:write','编辑接口权限资源','/menu_permission',2
  UNION ALL SELECT 159,2,'p-resource:delete','删除接口权限资源','/menu_permission',4
  UNION ALL SELECT 134,1,'role:write','角色授权配置','/menu/list_with_permissions',1
  UNION ALL SELECT 157,2,'role:write','角色授权配置','/menu/list_with_permissions',1
) seed
JOIN menu m ON m.menu_id=seed.menu_id AND m.biz_type=seed.biz_type
ON DUPLICATE KEY UPDATE menu_id=VALUES(menu_id),name=VALUES(name),uri=VALUES(uri),method=VALUES(method);

-- Preserve old platform menu and resource write/delete grants.
INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT DISTINCT rm.role_id,canonical.menu_id,canonical.menu_permission_id
FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id AND legacy.biz_type=2
JOIN menu_permission canonical ON canonical.biz_type=2
  AND canonical.permission=CASE legacy.permission
    WHEN 'system:platformMenuRoute:save' THEN 'p-menu:write'
    WHEN 'system:platformMenuRoute:update' THEN 'p-menu:write'
    WHEN 'system:platformMenuRoute:delete' THEN 'p-menu:delete'
    WHEN 'system:menuPermission:save' THEN 'p-resource:write'
    WHEN 'system:menuPermission:update' THEN 'p-resource:write'
    WHEN 'system:menuPermission:delete' THEN 'p-resource:delete'
  END
WHERE legacy.permission IN ('system:platformMenuRoute:save','system:platformMenuRoute:update',
  'system:platformMenuRoute:delete','system:menuPermission:save','system:menuPermission:update',
  'system:menuPermission:delete')
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);

-- Read access is retained for roles that could previously edit each family.
INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT DISTINCT rm.role_id,canonical.menu_id,canonical.menu_permission_id
FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id AND legacy.biz_type=2
JOIN menu_permission canonical ON canonical.biz_type=2 AND canonical.permission='p-menu:read'
WHERE legacy.permission IN ('system:platformMenuRoute:save','system:platformMenuRoute:update',
  'system:platformMenuRoute:delete')
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);

INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT DISTINCT rm.role_id,canonical.menu_id,canonical.menu_permission_id
FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id AND legacy.biz_type=2
JOIN menu_permission canonical ON canonical.biz_type=2 AND canonical.permission='p-resource:read'
WHERE legacy.permission IN ('system:menuPermission:save','system:menuPermission:update',
  'system:menuPermission:delete')
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);

-- The v1 role editor uses role:write for menu/resource pickers. Grant it only
-- to roles that already had role-management write authority in the same scope.
INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT DISTINCT rm.role_id,canonical.menu_id,canonical.menu_permission_id
FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id
  AND legacy.permission='adm-role:write'
JOIN menu_permission canonical ON canonical.biz_type=legacy.biz_type
  AND canonical.permission='role:write'
JOIN role r ON r.role_id=rm.role_id AND r.biz_type=legacy.biz_type
  AND ((r.biz_type=1 AND r.tenant_id IS NOT NULL) OR (r.biz_type=2 AND r.tenant_id IS NULL))
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);

COMMIT;
