SET NAMES utf8mb4;
USE mall4cloud_multishop;
ALTER TABLE shop_detail ADD COLUMN onboarding_pending TINYINT NOT NULL DEFAULT 0;
CREATE TABLE morrow_shop_application (
 application_id BIGINT NOT NULL,applicant_user_id BIGINT NOT NULL,details_json JSON NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',version INT NOT NULL DEFAULT 1,
 submitted_at DATETIME(3) NULL,decision_at DATETIME(3) NULL,rejection_reason VARCHAR(500) NULL,
 shop_id BIGINT NULL,merchant_user_id BIGINT NULL,merchant_username VARCHAR(16) NULL,
 merchant_activated TINYINT NOT NULL DEFAULT 0,created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
 PRIMARY KEY(application_id),UNIQUE KEY uk_application_applicant(applicant_user_id),
 UNIQUE KEY uk_application_shop(shop_id),UNIQUE KEY uk_application_merchant(merchant_user_id),KEY idx_application_queue(status,submitted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_shop_name_claim (
 shop_name VARCHAR(50) NOT NULL,shop_id BIGINT NOT NULL,application_id BIGINT NULL,
 PRIMARY KEY(shop_name),UNIQUE KEY uk_name_shop(shop_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci;
INSERT INTO morrow_shop_name_claim(shop_name,shop_id) SELECT shop_name,MIN(shop_id) FROM shop_detail WHERE shop_status<>-1 GROUP BY shop_name;
CREATE TABLE morrow_shop_application_operation (
 actor_sys_type TINYINT NOT NULL,actor_id BIGINT NOT NULL,business_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 action VARCHAR(16) NOT NULL,request_digest CHAR(64) NOT NULL,application_id BIGINT NOT NULL,response_json JSON NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(actor_sys_type,actor_id,business_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_shop_application_audit (
 audit_id BIGINT NOT NULL AUTO_INCREMENT,application_id BIGINT NOT NULL,actor_sys_type TINYINT NOT NULL,actor_id BIGINT NOT NULL,
 action VARCHAR(16) NOT NULL,version INT NOT NULL,reason VARCHAR(500) NOT NULL,details_json JSON NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(audit_id),KEY idx_application_audit(application_id,audit_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_auth;
CREATE TABLE morrow_merchant_activation (
 shop_id BIGINT NOT NULL,application_id BIGINT NOT NULL,applicant_user_id BIGINT NOT NULL,merchant_user_id BIGINT NOT NULL,
 merchant_username VARCHAR(16) NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 proof_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,request_hmac CHAR(64) NULL,verified_at DATETIME(3) NULL,
 activated_at DATETIME(3) NULL,version INT NOT NULL DEFAULT 1,
 PRIMARY KEY(shop_id),UNIQUE KEY uk_activation_application(application_id),UNIQUE KEY uk_activation_merchant(merchant_user_id),
 UNIQUE KEY uk_activation_key(applicant_user_id,proof_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_merchant_activation_audit (
 audit_id BIGINT NOT NULL AUTO_INCREMENT,shop_id BIGINT NOT NULL,actor_id BIGINT NOT NULL,action VARCHAR(16) NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(audit_id),KEY idx_activation_audit(shop_id,audit_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_leaf;
INSERT IGNORE INTO leaf_alloc(biz_tag,max_id,step,description,random_step) VALUES
 ('mall4cloud-shop-application',1000000,100,'shop application identity',10),
 ('mall4cloud-shop-detail',1000000,100,'reviewed shop identity',10);
USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
 SELECT 0,2,'morrow:application:2','/__applications','Layout','MorrowApplications','入驻审核',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:application:2' AND biz_type=2);
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method)
 SELECT MIN(menu_id),2,'application:read','入驻读取','/mall4cloud_multishop/p/shop_applications/**',1 FROM menu WHERE permission='morrow:application:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method)
 SELECT MIN(menu_id),2,'application:review','入驻审核','/mall4cloud_multishop/p/shop_applications/**',2 FROM menu WHERE permission='morrow:application:2' AND biz_type=2;
