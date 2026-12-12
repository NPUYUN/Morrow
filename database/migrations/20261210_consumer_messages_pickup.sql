SET NAMES utf8mb4;
USE mall4cloud_user;
CREATE TABLE consumer_message (
 message_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
 user_id BIGINT NOT NULL, source VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 event_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 payload_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 type VARCHAR(24) NOT NULL,title VARCHAR(100) NOT NULL,content TEXT NOT NULL,
 target_type VARCHAR(16) NOT NULL,target_id VARCHAR(20) DEFAULT NULL,
 visible TINYINT(1) NOT NULL,created_at DATETIME(3) NOT NULL,read_at DATETIME(3) NULL,
 PRIMARY KEY(message_id),UNIQUE KEY uk_message_event(source,event_key),
 KEY idx_message_inbox(user_id,visible,created_at,message_id),KEY idx_message_unread(user_id,visible,read_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE consumer_message_delivery (
 delivery_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,message_id BIGINT UNSIGNED NOT NULL,
 channel VARCHAR(24) NOT NULL,status VARCHAR(32) NOT NULL,mode VARCHAR(4) NOT NULL,
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
 PRIMARY KEY(delivery_id),UNIQUE KEY uk_message_channel(message_id,channel)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SMS_TEST records are test receipts, not real SMS delivery';
USE mall4cloud_order;
CREATE TABLE order_consumer_message_outbox (
 event_key VARCHAR(160) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 payload_json JSON NOT NULL,status VARCHAR(24) NOT NULL,global_xid VARCHAR(128) NULL,
 attempts INT NOT NULL DEFAULT 0,next_attempt_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),delivered_at DATETIME(3) NULL,
 PRIMARY KEY(event_key),KEY idx_message_dispatch(status,next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE order_test_pickup_slot (
 slot_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,starts_at DATETIME(3) NOT NULL,ends_at DATETIME(3) NOT NULL,
 capacity INT NOT NULL DEFAULT 20,booked INT NOT NULL DEFAULT 0,
 PRIMARY KEY(slot_id),UNIQUE KEY uk_pickup_start(starts_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE order_test_pickup (
 appointment_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,aftersale_id BIGINT UNSIGNED NOT NULL,
 user_id BIGINT NOT NULL,slot_id BIGINT UNSIGNED NOT NULL,idempotency_key VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 request_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 address_snapshot JSON NOT NULL,return_address_snapshot JSON NOT NULL,tracking_number VARCHAR(80) NOT NULL,
 status VARCHAR(16) NOT NULL DEFAULT 'BOOKED',stage VARCHAR(24) NOT NULL DEFAULT 'CREATED',
 created_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),updated_at DATETIME(3) NOT NULL DEFAULT (UTC_TIMESTAMP(3)),
 PRIMARY KEY(appointment_id),UNIQUE KEY uk_pickup_aftersale(aftersale_id),UNIQUE KEY uk_pickup_key(user_id,idempotency_key),
 KEY idx_pickup_replay(stage,slot_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='TEST only; replay never confirms merchant inspection or refunds';
CREATE TABLE order_test_pickup_event (
 appointment_id BIGINT UNSIGNED NOT NULL,status VARCHAR(24) NOT NULL,occurred_at DATETIME(3) NOT NULL,
 description VARCHAR(300) NOT NULL,PRIMARY KEY(appointment_id,status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
ALTER TABLE order_aftersale_return ADD COLUMN pickup_appointment_id BIGINT UNSIGNED NULL;
