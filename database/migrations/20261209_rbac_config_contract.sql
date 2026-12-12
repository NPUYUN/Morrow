-- Versioned platform-owned menu catalogs and allowlisted public storefront settings.
-- Existing role assignments and all private infrastructure values are retained.
USE mall4cloud_rbac;
SET @morrow_ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='menu' AND column_name='status'), 'SELECT 1', 'ALTER TABLE menu ADD COLUMN status TINYINT NOT NULL DEFAULT 1');
PREPARE morrow_stmt FROM @morrow_ddl;
EXECUTE morrow_stmt;
DEALLOCATE PREPARE morrow_stmt;
SET @morrow_ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='menu' AND column_name='version'), 'SELECT 1', 'ALTER TABLE menu ADD COLUMN version INT UNSIGNED NOT NULL DEFAULT 1');
PREPARE morrow_stmt FROM @morrow_ddl;
EXECUTE morrow_stmt;
DEALLOCATE PREPARE morrow_stmt;

START TRANSACTION;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,2,'morrow:settings:catalog','/__morrow_settings_catalog','Layout','MorrowSettingsCatalog','公开站点配置权限目录',1,0,1,0,0,9999
WHERE NOT EXISTS(SELECT 1 FROM menu WHERE biz_type=2 AND permission='morrow:settings:catalog');
SET @morrow_settings_menu=(SELECT MIN(menu_id) FROM menu WHERE biz_type=2 AND permission='morrow:settings:catalog');
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
(@morrow_settings_menu,2,'config:read','读取公开站点配置','/mall4cloud_platform/p/config/page',1),
(@morrow_settings_menu,2,'config:write','编辑公开站点配置','/mall4cloud_platform/sys_config/save',2);
-- No role_menu grants: each operator must explicitly receive the required capability.
COMMIT;

USE mall4cloud_platform;
SET @morrow_ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='sys_config' AND column_name='version'), 'SELECT 1', 'ALTER TABLE sys_config ADD COLUMN version INT UNSIGNED NOT NULL DEFAULT 1');
PREPARE morrow_stmt FROM @morrow_ddl;
EXECUTE morrow_stmt;
DEALLOCATE PREPARE morrow_stmt;
SET @morrow_ddl = IF(EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='sys_config' AND column_name='settings_updated_at'), 'SELECT 1', 'ALTER TABLE sys_config ADD COLUMN settings_updated_at DATETIME(3) NULL COMMENT ''UTC settings write time''');
PREPARE morrow_stmt FROM @morrow_ddl;
EXECUTE morrow_stmt;
DEALLOCATE PREPARE morrow_stmt;

-- Only derive existing published site values; absent values remain empty until configured.
START TRANSACTION;
INSERT IGNORE INTO sys_config(param_key,param_value,remark)
SELECT seed.param_key,COALESCE((SELECT CASE WHEN JSON_VALID(param_value) THEN JSON_UNQUOTE(JSON_EXTRACT(param_value,seed.json_path)) ELSE NULL END FROM sys_config existing WHERE existing.param_key='site.publicConfig'),''),seed.description
FROM (
  SELECT 'site.name' param_key,'$.siteName' json_path,'站点名称' description
  UNION ALL SELECT 'site.logoUrl','$.logoUrl','站点 HTTPS 标志地址'
  UNION ALL SELECT 'site.customerService','$.customerService','客服联系方式'
) seed;
INSERT IGNORE INTO sys_config(param_key,param_value,remark) VALUES
('site.agreementVersion','','已发布用户协议版本；必须与 TERMS 文档一致'),
('site.privacyVersion','','已发布隐私政策版本；必须与 PRIVACY 文档一致');
UPDATE sys_config SET settings_updated_at=UTC_TIMESTAMP(3)
WHERE param_key IN('site.name','site.logoUrl','site.customerService','site.agreementVersion','site.privacyVersion')
AND settings_updated_at IS NULL;
COMMIT;
