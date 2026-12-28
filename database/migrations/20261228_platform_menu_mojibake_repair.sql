-- Repair only the shipped platform labels imported with MySQL latin1 instead of UTF-8.
-- MySQL latin1 uses Windows-1252 mappings. Reproduce the exact bad bytes from the
-- known seed rather than trying to reinterpret arbitrary administrator input.
USE mall4cloud_rbac;

-- One atomic InnoDB update. Four English route names must remain unchanged.
UPDATE menu AS m
JOIN (
    SELECT seed.menu_id, seed.fix_name, seed.label,
           HEX(CONVERT(CONVERT(CAST(seed.label AS BINARY) USING latin1) USING utf8mb4)) AS bad_hex
    FROM (
        SELECT 155 AS menu_id, 1 AS fix_name, _utf8mb4'权限管理' AS label
        UNION ALL SELECT 156, 1, _utf8mb4'用户管理'
        UNION ALL SELECT 157, 1, _utf8mb4'角色管理'
        UNION ALL SELECT 158, 1, _utf8mb4'平台菜单管理'
        UNION ALL SELECT 159, 1, _utf8mb4'菜单资源'
        UNION ALL SELECT 160, 1, _utf8mb4'属性管理'
        UNION ALL SELECT 161, 1, _utf8mb4'品牌管理'
        UNION ALL SELECT 162, 0, _utf8mb4'分类管理'
        UNION ALL SELECT 164, 0, _utf8mb4'商品管理'
        UNION ALL SELECT 175, 1, _utf8mb4'商品管理'
        UNION ALL SELECT 178, 1, _utf8mb4'店铺菜单管理'
        UNION ALL SELECT 255, 0, _utf8mb4'平台管理'
        UNION ALL SELECT 256, 0, _utf8mb4'热搜管理'
        UNION ALL SELECT 257, 1, _utf8mb4'轮播图管理'
        UNION ALL SELECT 302, 1, _utf8mb4'店铺详情'
        UNION ALL SELECT 327, 1, _utf8mb4'店铺管理'
    ) AS seed
) AS repair ON repair.menu_id = m.menu_id
SET m.name = IF(repair.fix_name = 1 AND HEX(m.name) = repair.bad_hex, repair.label, m.name),
    m.title = IF(HEX(m.title) = repair.bad_hex, repair.label, m.title),
    m.version = m.version + 1
WHERE m.biz_type = 2
  AND ((repair.fix_name = 1 AND HEX(m.name) = repair.bad_hex) OR HEX(m.title) = repair.bad_hex);
