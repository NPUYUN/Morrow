SET NAMES utf8mb4;
USE mall4cloud_auth;
CREATE TABLE consumer_security_state (user_id BIGINT NOT NULL,version INT NOT NULL DEFAULT 1,PRIMARY KEY(user_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE consumer_phone_change (
 user_id BIGINT NOT NULL,source_version INT NOT NULL,request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 result_masked_phone VARCHAR(24) NOT NULL,result_version INT NOT NULL,event_json JSON NOT NULL,
 delivery_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',attempts INT NOT NULL DEFAULT 0,
 next_attempt_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),created_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),
 PRIMARY KEY(user_id,source_version),KEY idx_phone_notification(delivery_status,next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_product;
CREATE TABLE consumer_review_like (
 review_id BIGINT NOT NULL,user_id BIGINT NOT NULL,created_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),
 PRIMARY KEY(review_id,user_id),KEY idx_review_like_user(user_id,review_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE consumer_review_report (
 report_id BIGINT NOT NULL,review_id BIGINT NOT NULL,reporter_user_id BIGINT NOT NULL,
 reason VARCHAR(32) NOT NULL,description VARCHAR(500) NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 version INT NOT NULL DEFAULT 1,idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 decision VARCHAR(8) NULL,resolution_reason VARCHAR(500) NULL,resolved_by BIGINT NULL,
 resolution_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
 created_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),resolved_at DATETIME(3) NULL,
 PRIMARY KEY(report_id),UNIQUE KEY uq_review_report_key(reporter_user_id,idempotency_key),
 UNIQUE KEY uq_review_report_user(review_id,reporter_user_id),KEY idx_review_report_state(status,report_id),
 CONSTRAINT chk_review_report_status CHECK(status IN('PENDING','RESOLVED')),
 CONSTRAINT chk_review_report_decision CHECK(decision IS NULL OR decision IN('KEEP','HIDE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_platform;
CREATE TABLE morrow_platform_notice (
 notice_id BIGINT NOT NULL, title VARCHAR(100) NOT NULL, content MEDIUMTEXT NOT NULL,
 starts_at DATETIME(3) NOT NULL, ends_at DATETIME(3) NOT NULL,
 status INT NOT NULL DEFAULT 0, version INT NOT NULL DEFAULT 1, deleted TINYINT NOT NULL DEFAULT 0,
 PRIMARY KEY(notice_id),KEY idx_notice_public(deleted,status,starts_at,ends_at),
 CONSTRAINT chk_notice_window CHECK(ends_at>starts_at),CONSTRAINT chk_notice_status CHECK(status IN(0,1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_operation_audit (
 audit_id BIGINT NOT NULL AUTO_INCREMENT,actor_id BIGINT NOT NULL,sys_type INT NOT NULL,tenant_id BIGINT NOT NULL,
 action VARCHAR(64) NOT NULL,resource_type VARCHAR(50) NOT NULL,resource_id VARCHAR(128) NOT NULL,
 result VARCHAR(16) NOT NULL,reason VARCHAR(500) NOT NULL,request_id VARCHAR(128) NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),PRIMARY KEY(audit_id),
 KEY idx_operation_scope(tenant_id,created_at,audit_id),KEY idx_operation_actor(actor_id,created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_multishop;
CREATE TABLE morrow_operation_audit LIKE mall4cloud_platform.morrow_operation_audit;
INSERT INTO morrow_operation_audit(actor_id,sys_type,tenant_id,action,resource_type,resource_id,result,reason,request_id,created_at)
SELECT a.actor_id,1,COALESCE(e.shop_id,u.shop_id),CONCAT('STAFF_',a.action),'STAFF',CAST(a.employee_id AS CHAR),'SUCCEEDED',CONCAT('员工修订 ',a.version),CONCAT('legacy-shop-staff-',a.audit_id),a.created_at
FROM morrow_staff_audit a LEFT JOIN shop_user e ON e.shop_user_id=a.employee_id LEFT JOIN shop_user u ON u.shop_user_id=a.actor_id
WHERE COALESCE(e.shop_id,u.shop_id) IS NOT NULL;
USE mall4cloud_platform;
INSERT INTO morrow_operation_audit(actor_id,sys_type,tenant_id,action,resource_type,resource_id,result,reason,request_id,created_at)
SELECT actor_id,2,0,CONCAT('STAFF_',action),'STAFF',CAST(employee_id AS CHAR),'SUCCEEDED',CONCAT('员工修订 ',version),CONCAT('legacy-platform-staff-',audit_id),created_at FROM morrow_staff_audit;
USE mall4cloud_leaf;
INSERT INTO leaf_alloc(biz_tag,max_id,step,description,random_step)
SELECT 'mall4cloud-platform-notice',1000000,100,'morrow_platform_notice.notice_id',10
WHERE NOT EXISTS(SELECT 1 FROM leaf_alloc WHERE biz_tag='mall4cloud-platform-notice');
USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,2,'morrow:frozen:catalog:2','/__morrow_frozen_platform','Layout','MorrowFrozenPlatform','平台公告与审计',1,0,1,0,0,9999
WHERE NOT EXISTS(SELECT 1 FROM menu WHERE biz_type=2 AND permission='morrow:frozen:catalog:2');
SET @frozen_platform_menu=(SELECT MIN(menu_id) FROM menu WHERE biz_type=2 AND permission='morrow:frozen:catalog:2');
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
(@frozen_platform_menu,2,'p-notice:read','公告读取','/mall4cloud_platform/p/notices',1),
(@frozen_platform_menu,2,'p-notice:write','公告维护','/mall4cloud_platform/p/notices',2),
(@frozen_platform_menu,2,'p-notice:delete','公告删除','/mall4cloud_platform/p/notices',4),
(@frozen_platform_menu,2,'audit:read','审计读取','/mall4cloud_platform/p/audit-logs/page',1);
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,1,'morrow:frozen:catalog:1','/__morrow_frozen_merchant','Layout','MorrowFrozenMerchant','本店审计',1,0,1,0,0,9999
WHERE NOT EXISTS(SELECT 1 FROM menu WHERE biz_type=1 AND permission='morrow:frozen:catalog:1');
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method)
SELECT MIN(menu_id),1,'audit:read','本店审计读取','/mall4cloud_multishop/m/audit-logs/page',1 FROM menu WHERE biz_type=1 AND permission='morrow:frozen:catalog:1';

USE mall4cloud_auth;
CREATE TABLE consumer_wechat_binding(app_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,subject_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,user_id BIGINT NOT NULL,created_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),PRIMARY KEY(app_id,subject_hash),UNIQUE KEY uq_wechat_user(app_id,user_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE consumer_wechat_bind_operation(ticket_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,user_id BIGINT NULL,expires_at DATETIME(3) NOT NULL,created_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),PRIMARY KEY(ticket_hash),KEY idx_wechat_bind_expiry(expires_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_user;
CREATE TABLE consumer_wechat_subscription(user_id BIGINT NOT NULL,app_id VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,subject_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,template_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,decision VARCHAR(8) NOT NULL,version INT NOT NULL,updated_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),PRIMARY KEY(user_id,app_id,template_id),CONSTRAINT chk_wechat_decision CHECK(decision IN('ACCEPT','REJECT','BAN'))) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE consumer_wechat_subscription_history(event_id BIGINT NOT NULL AUTO_INCREMENT,user_id BIGINT NOT NULL,app_id VARCHAR(32) NOT NULL,template_id VARCHAR(128) NOT NULL,decision VARCHAR(8) NOT NULL,created_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),PRIMARY KEY(event_id),KEY idx_subscription_owner(user_id,event_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_order;
CREATE TABLE order_address_change(order_id BIGINT NOT NULL,user_id BIGINT NOT NULL,source_version INT NOT NULL,request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,old_snapshot_id BIGINT NOT NULL,new_snapshot_id BIGINT NOT NULL,reason VARCHAR(200) NOT NULL,freight_fee BIGINT NOT NULL,checked_rule_version INT NULL,created_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),PRIMARY KEY(order_id,source_version),KEY idx_address_change_owner(user_id,order_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE order_invoice(order_id BIGINT NOT NULL,user_id BIGINT NOT NULL,shop_id BIGINT NOT NULL,application_json JSON NOT NULL,status VARCHAR(16) NOT NULL,document_file_id BIGINT NULL,reason VARCHAR(500) NOT NULL,version INT NOT NULL,request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,processed_by BIGINT NOT NULL,processed_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),PRIMARY KEY(order_id),KEY idx_invoice_shop(shop_id,status,order_id),CONSTRAINT chk_invoice_state CHECK(status IN('COMPLETED','REJECTED'))) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE order_invoice_audit(audit_id BIGINT NOT NULL AUTO_INCREMENT,order_id BIGINT NOT NULL,actor_id BIGINT NOT NULL,shop_id BIGINT NOT NULL,decision VARCHAR(16) NOT NULL,reason VARCHAR(500) NOT NULL,source_version INT NOT NULL,request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,created_at DATETIME(3) NOT NULL DEFAULT(UTC_TIMESTAMP(3)),PRIMARY KEY(audit_id),UNIQUE KEY uq_invoice_revision(order_id,source_version)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_rbac;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method)
SELECT MIN(menu_id),1,'invoice:process','处理本店订单测试凭证','/mall4cloud_order/m/orders/{orderId}/invoice',2 FROM menu WHERE biz_type=1 AND permission='morrow:frozen:catalog:1';
