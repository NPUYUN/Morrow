-- Register exact capabilities only. Existing roles receive no new grants.
USE mall4cloud_rbac;
START TRANSACTION;
INSERT INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
 (152,1,'aftersale:read','读取本店售后','/m/aftersales/page',1),
 (152,1,'aftersale:review','审核本店售后','/m/aftersales/*/review',2),
 (152,1,'aftersale:inspect','本店退货验货','/m/aftersales/*/inspect',2),
 (152,1,'refund:retry','查证后重试本店退款','/m/refunds/*/retry',2),
 (152,1,'shop:read','读取本店退货地址','/m/return-address',1),
 (152,1,'shop:write','维护本店退货地址','/m/return-address',3),
 (152,1,'review:read','读取本店买家评价','/m/reviews/page',1),
 (152,1,'review:reply','回复本店公开评价','/m/reviews/*/reply',2),
 (175,2,'review:audit','审核买家评价','/p/reviews/page',1)
ON DUPLICATE KEY UPDATE permission=VALUES(permission);
COMMIT;
