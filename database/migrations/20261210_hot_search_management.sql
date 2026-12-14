SET NAMES utf8mb4;
USE mall4cloud_multishop;
ALTER TABLE hot_search ADD COLUMN version INT NOT NULL DEFAULT 1;
USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,1,'morrow:hot-search:merchant','/__morrow_hot_m','Layout','MorrowHotMerchant','店铺热搜权限',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:hot-search:merchant' AND biz_type=1);
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,2,'morrow:hot-search:platform','/__morrow_hot_p','Layout','MorrowHotPlatform','平台热搜权限',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:hot-search:platform' AND biz_type=2);
SET @hm=(SELECT MIN(menu_id) FROM menu WHERE permission='morrow:hot-search:merchant' AND biz_type=1);
SET @hp=(SELECT MIN(menu_id) FROM menu WHERE permission='morrow:hot-search:platform' AND biz_type=2);
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
(@hm,1,'adm-hot:read','热搜读取','/mall4cloud_multishop/admin/hot_search',1),
(@hm,1,'adm-hot:write','热搜新建','/mall4cloud_multishop/admin/hot_search',2),
(@hm,1,'adm-hot:write','热搜编辑','/mall4cloud_multishop/admin/hot_search',3),
(@hm,1,'adm-hot:delete','热搜删除','/mall4cloud_multishop/admin/hot_search',4),
(@hp,2,'adm-hot:read','热搜读取','/mall4cloud_multishop/admin/hot_search',1),
(@hp,2,'adm-hot:write','热搜新建','/mall4cloud_multishop/admin/hot_search',2),
(@hp,2,'adm-hot:write','热搜编辑','/mall4cloud_multishop/admin/hot_search',3),
(@hp,2,'adm-hot:delete','热搜删除','/mall4cloud_multishop/admin/hot_search',4);
