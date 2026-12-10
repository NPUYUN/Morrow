USE mall4cloud_multishop;
CREATE TABLE IF NOT EXISTS morrow_shop_freight_rule (
  shop_id BIGINT NOT NULL PRIMARY KEY,
  default_fee BIGINT NOT NULL,
  free_threshold_fee BIGINT NULL,
  regions_json JSON NOT NULL,
  version INT NOT NULL,
  updated_by BIGINT NOT NULL,
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,1,'morrow:freight:catalog','/__morrow_freight','Layout','MorrowFreight','店铺运费权限目录',1,0,1,0,0,9999
WHERE NOT EXISTS (SELECT 1 FROM menu WHERE biz_type=1 AND permission='morrow:freight:catalog');
SET @freight_menu = (SELECT MIN(menu_id) FROM menu WHERE biz_type=1 AND permission='morrow:freight:catalog');
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
(@freight_menu,1,'freight:read','读取运费规则','/mall4cloud_multishop/m/freight-rule',1),
(@freight_menu,1,'freight:write','修改运费规则','/mall4cloud_multishop/m/freight-rule',3);
