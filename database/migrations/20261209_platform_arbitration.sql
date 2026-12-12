-- Platform arbitration audit; no existing business rows or role grants are rewritten.
USE mall4cloud_order;
CREATE TABLE IF NOT EXISTS order_aftersale_platform_arbitration (
  arbitration_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  aftersale_id BIGINT UNSIGNED NOT NULL,
  actor_id BIGINT UNSIGNED NOT NULL,
  approval_version INT UNSIGNED NOT NULL,
  decision VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  reason VARCHAR(500) NOT NULL,
  refund_goods_fee BIGINT NOT NULL,
  refund_freight_fee BIGINT NOT NULL,
  idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
  PRIMARY KEY (arbitration_id),
  UNIQUE KEY uk_aftersale_platform_decision_version (aftersale_id,approval_version),
  KEY idx_aftersale_platform_actor (actor_id,created_at,arbitration_id),
  CONSTRAINT chk_aftersale_platform_decision CHECK (decision IN ('APPROVE_RETURN','APPROVE_REFUND','REJECT')),
  CONSTRAINT chk_aftersale_platform_amount CHECK (refund_goods_fee>=0 AND refund_freight_fee>=0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Auditable platform decisions tied to the original aftersale and CAS version';

USE mall4cloud_rbac;
START TRANSACTION;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,2,'morrow:arbitration:catalog','/__morrow_arbitration_catalog','Layout',
       'MorrowPlatformArbitration','平台售后仲裁权限目录',1,0,1,0,0,9999
WHERE NOT EXISTS (SELECT 1 FROM menu WHERE biz_type=2 AND permission='morrow:arbitration:catalog');
SET @morrow_arbitration_menu=(SELECT MIN(menu_id) FROM menu WHERE biz_type=2 AND permission='morrow:arbitration:catalog');
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
 (@morrow_arbitration_menu,2,'aftersale:arbitrate','平台售后仲裁','/mall4cloud_order/p/aftersales/page',1);
-- The existing exact RBAC resolver also protects detail and POST arbitrate with this capability.
-- Deliberately no role_menu or role_menu_permission insertion.
COMMIT;
