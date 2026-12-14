SET NAMES utf8mb4;
USE mall4cloud_multishop;
CREATE TABLE morrow_shop_settings (
 shop_id BIGINT NOT NULL,description VARCHAR(500) NOT NULL DEFAULT '',contact_phone VARCHAR(11) NULL,business_address VARCHAR(200) NULL,
 logo_file_id BIGINT NULL,logo_owner_sys_type TINYINT NULL,logo_owner_user_id BIGINT NULL,logo_owner_tenant_id BIGINT NULL,
 version INT NOT NULL DEFAULT 1,PRIMARY KEY(shop_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_shop_settings_audit (
 audit_id BIGINT NOT NULL AUTO_INCREMENT,shop_id BIGINT NOT NULL,actor_sys_type TINYINT NOT NULL,actor_id BIGINT NOT NULL,
 action VARCHAR(16) NOT NULL,version INT NOT NULL,reason VARCHAR(500) NOT NULL,details_json JSON NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(audit_id),KEY idx_shop_settings_audit(shop_id,audit_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_shop_status_operation (
 actor_id BIGINT NOT NULL,business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,request_digest CHAR(64) NOT NULL,
 shop_id BIGINT NOT NULL,response_json JSON NOT NULL,created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(actor_id,business_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
 SELECT 0,1,'morrow:business:1','/__business_1','Layout','MorrowBusiness1','店铺经营资料',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:business:1' AND biz_type=1);
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
 SELECT 0,2,'morrow:business:2','/__business_2','Layout','MorrowBusiness2','经营与监控',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:business:2' AND biz_type=2);
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),1,'shop:read','本店资料读取','/mall4cloud_multishop/m/shop_detail/info',1 FROM menu WHERE permission='morrow:business:1' AND biz_type=1;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),1,'shop:write','本店资料维护','/mall4cloud_multishop/m/shop_detail/info',3 FROM menu WHERE permission='morrow:business:1' AND biz_type=1;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'shop:read','店铺查询','/mall4cloud_multishop/platform/shop_detail/**',1 FROM menu WHERE permission='morrow:business:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'shop:write','店铺资料维护','/mall4cloud_multishop/platform/shop_detail/update_shop',3 FROM menu WHERE permission='morrow:business:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'shop:status','店铺经营状态','/mall4cloud_multishop/platform/shops/**',2 FROM menu WHERE permission='morrow:business:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'monitor:read','服务监控读取','/mall4cloud_platform/p/monitoring',1 FROM menu WHERE permission='morrow:business:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),1,'dashboard:read','本店工作台读取','/mall4cloud_multishop/m/dashboard',1 FROM menu WHERE permission='morrow:business:1' AND biz_type=1;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'dashboard:read','平台工作台读取','/mall4cloud_platform/p/dashboard',1 FROM menu WHERE permission='morrow:business:2' AND biz_type=2;
