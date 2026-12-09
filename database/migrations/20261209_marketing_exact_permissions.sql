-- Register the implemented coupon/points management capabilities only.
-- This directory is additive: no existing menu/resource/role assignment is rewritten.
-- Requires the standard RBAC schema; no permission is automatically granted to any role.
USE mall4cloud_rbac;
START TRANSACTION;

-- Auto-generated IDs avoid collisions with existing or independently installed menus.
-- The stable private marker makes repeated serial migration runs reuse the same containers.
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,1,'morrow:marketing:catalog','/__morrow_marketing_catalog','Layout',
       'MorrowMarketingMerchant','商家营销权限目录',1,0,1,0,0,9999
WHERE NOT EXISTS (SELECT 1 FROM menu WHERE biz_type=1 AND permission='morrow:marketing:catalog');
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,2,'morrow:marketing:catalog','/__morrow_marketing_catalog','Layout',
       'MorrowMarketingPlatform','平台营销权限目录',1,0,1,0,0,9999
WHERE NOT EXISTS (SELECT 1 FROM menu WHERE biz_type=2 AND permission='morrow:marketing:catalog');

SET @morrow_marketing_merchant_menu = (
  SELECT MIN(menu_id) FROM menu WHERE biz_type=1 AND permission='morrow:marketing:catalog'
);
SET @morrow_marketing_platform_menu = (
  SELECT MIN(menu_id) FROM menu WHERE biz_type=2 AND permission='morrow:marketing:catalog'
);

-- A code may cover several exact controller actions. PermissionFeignController
-- resolves the complete method/path/service/identity matrix before generic URI rows.
-- INSERT IGNORE retains any existing canonical code and its original menu/grants.
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
 (@morrow_marketing_merchant_menu,1,'m-coupon:read','读取本店优惠券','/mall4cloud_multishop/m/coupons/page',1),
 (@morrow_marketing_merchant_menu,1,'m-coupon:write','创建及编辑本店优惠券','/mall4cloud_multishop/m/coupons',2),
 (@morrow_marketing_merchant_menu,1,'m-coupon:delete','删除本店优惠券','/mall4cloud_multishop/m/coupons',4),
 (@morrow_marketing_merchant_menu,1,'promotion:publish','发布本店营销权益','/mall4cloud_multishop/m/coupons/*/publish',2),
 (@morrow_marketing_merchant_menu,1,'promotion:disable','停发本店营销权益','/mall4cloud_multishop/m/coupons/*/disable',2),
 (@morrow_marketing_platform_menu,2,'p-coupon:read','读取平台优惠券','/mall4cloud_platform/p/coupons/page',1),
 (@morrow_marketing_platform_menu,2,'p-coupon:write','创建及编辑平台优惠券','/mall4cloud_platform/p/coupons',2),
 (@morrow_marketing_platform_menu,2,'p-coupon:delete','删除平台优惠券','/mall4cloud_platform/p/coupons',4),
 (@morrow_marketing_platform_menu,2,'promotion:publish','发布平台营销权益','/mall4cloud_platform/p/coupons/*/publish',2),
 (@morrow_marketing_platform_menu,2,'promotion:disable','停发平台营销权益','/mall4cloud_platform/p/coupons/*/disable',2),
 (@morrow_marketing_platform_menu,2,'points:adjust','有依据的消费者积分纠错','/mall4cloud_user/p/points/adjustments',2);

COMMIT;
-- Run under the migration registry's serial upgrade lock. Existing restricted
-- seed roles keep their original capabilities; assignments are explicit RBAC actions.
