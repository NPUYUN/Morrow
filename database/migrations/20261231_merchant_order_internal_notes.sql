-- Store-only order notes are kept outside buyer-visible order and order-detail projections.
USE mall4cloud_order;

CREATE TABLE IF NOT EXISTS order_merchant_internal_note (
  order_id BIGINT UNSIGNED NOT NULL,
  shop_id BIGINT NOT NULL,
  note VARCHAR(1000) NOT NULL,
  version INT NOT NULL,
  updated_by BIGINT NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (order_id),
  KEY idx_order_merchant_note_shop (shop_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Merchant-only internal order notes';

USE mall4cloud_rbac;
START TRANSACTION;

INSERT INTO menu_permission(menu_id,biz_type,permission,name,uri,method)
VALUES (148,1,'order:note:write','编辑订单内部备注','/m/order/*/internal-note',3)
ON DUPLICATE KEY UPDATE menu_id=VALUES(menu_id),name=VALUES(name),uri=VALUES(uri),method=VALUES(method);

-- Reuse the existing order-management write roles. Read-only order employees do not receive this grant.
INSERT INTO role_menu(role_id,menu_id,menu_permission_id)
SELECT DISTINCT granted.role_id, note_permission.menu_id, note_permission.menu_permission_id
FROM role_menu granted
JOIN menu_permission shipping ON shipping.menu_permission_id=granted.menu_permission_id
JOIN role_menu readable ON readable.role_id=granted.role_id
JOIN menu_permission order_read ON order_read.menu_permission_id=readable.menu_permission_id
JOIN menu_permission note_permission ON note_permission.biz_type=shipping.biz_type
  AND note_permission.permission='order:note:write'
WHERE shipping.biz_type=1 AND shipping.permission='order:ship'
  AND order_read.biz_type=1 AND order_read.permission='order:read'
ON DUPLICATE KEY UPDATE role_id=VALUES(role_id);

COMMIT;
