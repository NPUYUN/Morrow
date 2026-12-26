SET NAMES utf8mb4;
USE mall4cloud_order;

CREATE TABLE order_merchant_message (
 message_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
 event_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 scope VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 source_id BIGINT UNSIGNED NOT NULL,
 shop_id BIGINT UNSIGNED NOT NULL,
 event_code VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 title VARCHAR(120) NOT NULL,
 content TEXT NOT NULL,
 target_type VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 target_id BIGINT UNSIGNED NOT NULL,
 witness_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 global_xid VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL,
 visibility_status VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
 PRIMARY KEY (message_id),
 UNIQUE KEY uk_merchant_message_event (event_key),
 KEY idx_merchant_message_inbox (shop_id,scope,visibility_status,created_at,message_id),
 KEY idx_merchant_message_global (visibility_status,message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Durable store-scoped merchant inbox and Seata visibility gate';

CREATE TABLE order_merchant_message_read (
 message_id BIGINT UNSIGNED NOT NULL,
 user_id BIGINT UNSIGNED NOT NULL,
 read_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
 PRIMARY KEY (message_id,user_id),
 KEY idx_merchant_message_read_user (user_id,read_at,message_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Per-employee read markers for merchant inbox messages';
