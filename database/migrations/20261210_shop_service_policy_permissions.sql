USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,1,'morrow:service-policy:catalog','/__morrow_service_policy','Layout','MorrowServicePolicy','店铺服务政策权限目录',1,0,1,0,0,9999
WHERE NOT EXISTS (SELECT 1 FROM menu WHERE biz_type=1 AND permission='morrow:service-policy:catalog');
SET @policy_menu = (SELECT MIN(menu_id) FROM menu WHERE biz_type=1 AND permission='morrow:service-policy:catalog');
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
(@policy_menu,1,'service-policy:read','读取店铺服务政策','/mall4cloud_multishop/m/service-policy',1),
(@policy_menu,1,'service-policy:write','修改店铺服务政策','/mall4cloud_multishop/m/service-policy',3);
