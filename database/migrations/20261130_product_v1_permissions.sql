-- Canonical frozen-v1 product grants. Apply after product_stock_permissions and
-- rbac_session_permissions. PermissionFeignController resolves every supported
-- product URI + method before generic URI rows: one permission code can therefore
-- cover detail/list reads and POST/PUT writes without ambiguous duplicate rows.
-- No platform role receives review/offline automatically. In particular, the
-- local dashboard-only platform role remains read-only for its existing grants.
USE mall4cloud_rbac;
START TRANSACTION;

INSERT INTO menu_permission(menu_id,biz_type,permission,name,uri,method)
VALUES
  (152,1,'product:read','读取本店商品','/admin/spu/page',1),
  (152,1,'product:write','编辑本店商品','/admin/spu',2),
  (152,1,'product:delete','删除本店商品','/admin/spu',4),
  (152,1,'product:publish','本店上下架与送审','/admin/spu/prod_status',3),
  (175,2,'product:read','读取平台商品','/admin/spu/platform_page',1),
  (175,2,'product:review','审核商品','/p/spu/reviews/page',1),
  (175,2,'product:offline','违规下架商品','/p/spu/*/offline',2)
ON DUPLICATE KEY UPDATE menu_id=VALUES(menu_id),name=VALUES(name),
  uri=VALUES(uri),method=VALUES(method);

-- Preserve only the capabilities with a direct legacy equivalent. Merchant
-- save/update/updateData all map to the same frozen-v1 product:write grant;
-- merchant status maps to publish, which also permits the new submit-review.
-- Platform old reads retain reads, never review/offline or merchant mutations.
INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT DISTINCT rm.role_id,canonical.menu_id,canonical.menu_permission_id
FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id
JOIN role r ON r.role_id=rm.role_id AND r.biz_type=legacy.biz_type
JOIN menu_permission canonical ON canonical.biz_type=legacy.biz_type
  AND canonical.permission=CASE
    WHEN legacy.biz_type=1 AND legacy.permission IN
      ('product:product:read','product:product:page','product:product:info') THEN 'product:read'
    WHEN legacy.biz_type=1 AND legacy.permission IN
      ('product:product:save','product:product:update','product:product:updateData') THEN 'product:write'
    WHEN legacy.biz_type=1 AND legacy.permission='product:product:delete' THEN 'product:delete'
    WHEN legacy.biz_type=1 AND legacy.permission='product:product:status' THEN 'product:publish'
    WHEN legacy.biz_type=2 AND legacy.permission IN
      ('product:product:info','product:product:read','product:product:page','product:product:platformPage') THEN 'product:read'
  END
WHERE legacy.permission LIKE 'product:product:%'
  AND ((legacy.biz_type=1 AND r.tenant_id IS NOT NULL) OR (legacy.biz_type=2 AND r.tenant_id IS NULL))
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);

-- Retire old SPU mappings after copying grants. Keeping both would let the
-- generic first matching row deny a correctly granted canonical permission.
DELETE rm FROM role_menu rm
JOIN menu_permission legacy ON legacy.menu_permission_id=rm.menu_permission_id
WHERE legacy.permission LIKE 'product:product:%'
  AND (legacy.uri='/admin/spu' OR legacy.uri LIKE '/admin/spu/%');
DELETE FROM menu_permission
WHERE permission LIKE 'product:product:%'
  AND (uri='/admin/spu' OR uri LIKE '/admin/spu/%');

COMMIT;
-- Restart RBAC/product/gateway after applying so URI/user permission caches do
-- not retain the retired legacy codes. Production review/offline assignments
-- remain explicit role-management actions and are not part of this migration.
