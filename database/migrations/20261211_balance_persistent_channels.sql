SET NAMES utf8mb4;
USE mall4cloud_payment;
CREATE TABLE morrow_balance_account (
 user_id BIGINT NOT NULL,balance_fee BIGINT NOT NULL DEFAULT 0,reserved_fee BIGINT NOT NULL DEFAULT 0,
 version INT NOT NULL DEFAULT 1,PRIMARY KEY(user_id),
 CONSTRAINT chk_balance_account CHECK(balance_fee>=0 AND reserved_fee>=0 AND reserved_fee<=balance_fee)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_balance_hold (
 attempt_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,user_id BIGINT NOT NULL,
 payment_group_id VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,amount_fee BIGINT NOT NULL,
 status VARCHAR(16) NOT NULL,refunded_fee BIGINT NOT NULL DEFAULT 0,proof_hash CHAR(64) NOT NULL,
 paid_at DATETIME(3) NULL,PRIMARY KEY(attempt_id),KEY idx_balance_hold_user(user_id),
 CONSTRAINT chk_balance_hold CHECK(amount_fee>0 AND refunded_fee>=0 AND refunded_fee<=amount_fee)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_balance_ledger (
 entry_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,business_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 user_id BIGINT NOT NULL,type VARCHAR(24) NOT NULL,delta_fee BIGINT NOT NULL,reserved_delta BIGINT NOT NULL,
 balance_after_fee BIGINT NOT NULL,reserved_after_fee BIGINT NOT NULL,request_hash CHAR(64) NOT NULL,
 actor_id BIGINT NULL,reason VARCHAR(200) NOT NULL,created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
 PRIMARY KEY(entry_id),UNIQUE KEY uk_balance_business(business_key),KEY idx_balance_ledger(user_id,entry_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_test_payment (
 attempt_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,user_id BIGINT NOT NULL,channel VARCHAR(16) NOT NULL,
 amount_fee BIGINT NOT NULL,currency CHAR(3) NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
 provider_no VARCHAR(36) NOT NULL,version INT NOT NULL DEFAULT 1,paid_at DATETIME(3) NULL,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(attempt_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_test_refund (
 refund_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,attempt_id VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 amount_fee BIGINT NOT NULL,currency CHAR(3) NOT NULL,status VARCHAR(16) NOT NULL DEFAULT 'PENDING',version INT NOT NULL DEFAULT 1,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(refund_id),KEY idx_test_refund_attempt(attempt_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE morrow_test_payment_event (
 business_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,request_hash CHAR(64) NOT NULL,
 user_id BIGINT NOT NULL,resource_id VARCHAR(128) NOT NULL,outcome VARCHAR(16) NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),PRIMARY KEY(business_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_rbac;
INSERT INTO menu(parent_id,biz_type,permission,path,component,name,title,hidden,always_show,no_cache,breadcrumb,affix,seq)
SELECT 0,2,'morrow:balance:platform','/__morrow_balance','Layout','MorrowBalance','余额资金管理',1,0,1,0,0,9999 WHERE NOT EXISTS(SELECT 1 FROM menu WHERE permission='morrow:balance:platform' AND biz_type=2);
SET @balance_menu=(SELECT MIN(menu_id) FROM menu WHERE permission='morrow:balance:platform' AND biz_type=2);
INSERT IGNORE INTO menu_permission(menu_id,biz_type,permission,name,uri,method) VALUES
(@balance_menu,2,'balance:read','余额账户读取','/mall4cloud_payment/p/balance/accounts/**',1),
(@balance_menu,2,'balance:test-credit','受控测试入账','/mall4cloud_payment/p/balance/test-credits',2);

USE mall4cloud_auth;
ALTER TABLE consumer_payment_proof DROP INDEX uk_payment_proof_intent, ADD KEY idx_payment_proof_intent(user_id,intent_id);
