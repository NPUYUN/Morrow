SET NAMES utf8mb4;
USE mall4cloud_user;
CREATE TABLE morrow_member_level (
 member_level_id BIGINT NOT NULL AUTO_INCREMENT,name VARCHAR(30) NOT NULL,status TINYINT NOT NULL DEFAULT 1,
 version INT NOT NULL DEFAULT 1,PRIMARY KEY(member_level_id),UNIQUE KEY uk_level_name(name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO morrow_member_level(member_level_id,name,status) VALUES(1,'普通会员',1);
CREATE TABLE morrow_member_profile (
 user_id BIGINT NOT NULL,member_level_id BIGINT NOT NULL DEFAULT 1,version INT NOT NULL DEFAULT 1,
 PRIMARY KEY(user_id),KEY idx_member_level(member_level_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
INSERT INTO morrow_member_profile(user_id) SELECT user_id FROM `user`;
CREATE TABLE morrow_member_audit (
 audit_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,actor_id BIGINT NOT NULL,resource_id BIGINT NOT NULL,
 resource_type VARCHAR(16) NOT NULL,before_json JSON NULL,after_json JSON NOT NULL,reason VARCHAR(200) NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(audit_id),KEY idx_member_audit(resource_type,resource_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_auth;
CREATE TABLE consumer_payment_credential (
 user_id BIGINT NOT NULL,password_hash VARCHAR(100) NOT NULL,failed_attempts INT NOT NULL DEFAULT 0,
 locked_until DATETIME(3) NULL,version INT NOT NULL DEFAULT 1,updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
 PRIMARY KEY(user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE consumer_payment_proof (
 proof_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,user_id BIGINT NOT NULL,
 intent_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,amount_fee BIGINT NOT NULL,currency CHAR(3) NOT NULL,
 credential_version INT NOT NULL,expires_at DATETIME(3) NOT NULL,consumed_at DATETIME(3) NULL,
 PRIMARY KEY(proof_hash),UNIQUE KEY uk_payment_proof_intent(user_id,intent_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq) SELECT 0,1,'morrow:members:1','/__members_1','Layout','MorrowMembers1','会员与等级',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:members:1' AND biz_type=1);
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq) SELECT 0,2,'morrow:members:2','/__members_2','Layout','MorrowMembers2','会员与等级',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:members:2' AND biz_type=2);
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'member:read','会员读取','/mall4cloud_user/p/members',1 FROM menu WHERE permission='morrow:members:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'member:write','会员修改','/mall4cloud_user/p/members',3 FROM menu WHERE permission='morrow:members:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'member:read','等级读取','/mall4cloud_user/p/member-levels',1 FROM menu WHERE permission='morrow:members:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'member:write','等级新建','/mall4cloud_user/p/member-levels',2 FROM menu WHERE permission='morrow:members:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'member:write','等级修改','/mall4cloud_user/p/member-levels',3 FROM menu WHERE permission='morrow:members:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),1,'member-level:read','会员等级读取','/mall4cloud_user/m/member-levels',1 FROM menu WHERE permission='morrow:members:1' AND biz_type=1;

INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'member:read','会员详情和分页','/mall4cloud_user/p/members/**',1 FROM menu WHERE permission='morrow:members:2' AND biz_type=2;
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) SELECT MIN(menu_id),2,'member:write','会员修改','/mall4cloud_user/p/members/**',3 FROM menu WHERE permission='morrow:members:2' AND biz_type=2;
