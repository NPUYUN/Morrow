-- Add explicit read permissions for the two v1 workbench endpoints.
-- Applying this repeatedly is safe; existing permissions are updated by their unique key.
USE mall4cloud_rbac;

START TRANSACTION;

-- Reuse the old resource ID when there is no canonical v1 resource yet, so all
-- existing role relationships keep referring to the same permission row.
UPDATE menu_permission legacy
LEFT JOIN menu_permission canonical
  ON canonical.biz_type=legacy.biz_type AND canonical.permission='dashboard:read'
SET legacy.permission='dashboard:read'
WHERE legacy.permission='workbench:dashboard:read'
  AND legacy.biz_type IN (1,2)
  AND canonical.menu_permission_id IS NULL;

INSERT INTO menu_permission(menu_id,biz_type,permission,name,uri,method)
VALUES
  (147,1,'dashboard:read','查看商家工作台','/m/dashboard',1),
  (255,2,'dashboard:read','查看平台工作台','/p/dashboard',1)
ON DUPLICATE KEY UPDATE
  menu_id=VALUES(menu_id),name=VALUES(name),uri=VALUES(uri),method=VALUES(method);

-- If both spellings already exist, preserve grants by linking their roles to
-- the canonical resource before removing only the superseded alias.
INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT rm.role_id,canonical.menu_id,canonical.menu_permission_id
FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id
JOIN menu_permission canonical ON canonical.biz_type=legacy.biz_type
  AND canonical.permission='dashboard:read'
WHERE legacy.permission='workbench:dashboard:read' AND legacy.biz_type IN (1,2)
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);

DELETE rm FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id
WHERE legacy.permission='workbench:dashboard:read' AND legacy.biz_type IN (1,2);

DELETE FROM menu_permission
WHERE permission='workbench:dashboard:read' AND biz_type IN (1,2);

-- Dashboard access is a read-only baseline capability for roles in the matching
-- tenant/system boundary. Other workbench operations remain protected separately.
INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT r.role_id,mp.menu_id,mp.menu_permission_id
FROM role r
JOIN menu_permission mp ON mp.biz_type=r.biz_type
WHERE mp.permission='dashboard:read'
  AND ((r.biz_type=1 AND r.tenant_id IS NOT NULL)
       OR (r.biz_type=2 AND r.tenant_id IS NULL))
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);

COMMIT;
