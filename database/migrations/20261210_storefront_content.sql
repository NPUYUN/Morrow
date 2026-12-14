USE mall4cloud_multishop;
CREATE TABLE IF NOT EXISTS morrow_storefront_scope (shop_id BIGINT NOT NULL PRIMARY KEY) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE IF NOT EXISTS morrow_storefront_section (
 section_id BIGINT UNSIGNED NOT NULL PRIMARY KEY,shop_id BIGINT NOT NULL,client VARCHAR(4) NOT NULL,
 body_json JSON NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',seq INT NOT NULL DEFAULT 0,
 starts_at DATETIME(3) NOT NULL,ends_at DATETIME(3) NOT NULL,version INT NOT NULL DEFAULT 1,
 updated_by BIGINT NOT NULL,KEY idx_section_scope(shop_id,client,status,seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
ALTER TABLE index_img MODIFY img_url VARCHAR(2048) NOT NULL,
 ADD COLUMN title VARCHAR(100) NOT NULL DEFAULT '',ADD COLUMN position VARCHAR(16) NOT NULL DEFAULT 'HERO',
 ADD COLUMN link_type VARCHAR(16) NULL,ADD COLUMN link_value VARCHAR(2048) NULL,
 ADD COLUMN starts_at DATETIME(3) NULL,ADD COLUMN ends_at DATETIME(3) NULL,
 ADD COLUMN version INT NOT NULL DEFAULT 1,ADD COLUMN file_id BIGINT NULL,
 ADD COLUMN file_owner_user_id BIGINT NULL,ADD COLUMN file_reference_id VARCHAR(128) NULL;
USE mall4cloud_leaf;
INSERT INTO leaf_alloc(biz_tag,max_id,step,description,random_step)
SELECT 'mall4cloud-storefront-section',100000,100,'storefront section',10
WHERE NOT EXISTS(SELECT 1 FROM leaf_alloc WHERE biz_tag='mall4cloud-storefront-section');

USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,1,'morrow:storefront:merchant','/__morrow_storefront_m','Layout','MorrowMerchantStorefront','店铺首页编排',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:storefront:merchant' AND biz_type=1);
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,2,'morrow:storefront:platform','/__morrow_storefront_p','Layout','MorrowPlatformStorefront','平台首页编排',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:storefront:platform' AND biz_type=2);
SET @sm=(SELECT MIN(menu_id) FROM menu WHERE permission='morrow:storefront:merchant' AND biz_type=1);
SET @sp=(SELECT MIN(menu_id) FROM menu WHERE permission='morrow:storefront:platform' AND biz_type=2);
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
(@sm,1,'storefront:read','首页配置读取','/mall4cloud_multishop/m/storefront',1),
(@sm,1,'storefront:write','首页配置写入','/mall4cloud_multishop/m/storefront',3),
(@sp,2,'storefront:read','首页配置读取','/mall4cloud_multishop/p/storefront',1),
(@sp,2,'storefront:write','首页配置写入','/mall4cloud_multishop/p/storefront',3);
