USE mall4cloud_multishop;
ALTER TABLE morrow_marketing_activity ADD COLUMN banner_url VARCHAR(2048) NULL, ADD COLUMN banner_owner_user_id BIGINT NULL, ADD COLUMN banner_reference_id VARCHAR(128) NULL;
CREATE TABLE IF NOT EXISTS morrow_file_release_outbox (
 release_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY, request_json JSON NOT NULL,
 attempts INT NOT NULL DEFAULT 0, next_attempt_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 completed_at DATETIME(3) NULL, KEY idx_file_release_pending(completed_at,next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_leaf;
INSERT INTO leaf_alloc(biz_tag,max_id,step,description,random_step)
SELECT 'mall4cloud-marketing-activity',100000,100,'marketing activity',10
WHERE NOT EXISTS(SELECT 1 FROM leaf_alloc WHERE biz_tag='mall4cloud-marketing-activity');

USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,1,'morrow:activity:merchant','/__morrow_activity_m','Layout','MorrowMerchantActivity','商家活动权限',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:activity:merchant' AND biz_type=1);
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,2,'morrow:activity:platform','/__morrow_activity_p','Layout','MorrowPlatformActivity','平台活动权限',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:activity:platform' AND biz_type=2);
SET @activity_m=(SELECT MIN(menu_id) FROM menu WHERE permission='morrow:activity:merchant' AND biz_type=1);
SET @activity_p=(SELECT MIN(menu_id) FROM menu WHERE permission='morrow:activity:platform' AND biz_type=2);
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
(@activity_m,1,'m-act:read','活动读取','/mall4cloud_multishop/m/activities',1),
(@activity_m,1,'m-act:write','活动创建','/mall4cloud_multishop/m/activities',2),
(@activity_m,1,'m-act:write','活动编辑','/mall4cloud_multishop/m/activities',3),
(@activity_m,1,'m-act:delete','活动删除','/mall4cloud_multishop/m/activities',4),
(@activity_p,2,'p-act:read','活动读取','/mall4cloud_multishop/p/activities',1),
(@activity_p,2,'p-act:write','活动创建','/mall4cloud_multishop/p/activities',2),
(@activity_p,2,'p-act:write','活动编辑','/mall4cloud_multishop/p/activities',3),
(@activity_p,2,'p-act:delete','活动删除','/mall4cloud_multishop/p/activities',4);
