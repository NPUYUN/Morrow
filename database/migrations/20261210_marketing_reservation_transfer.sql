USE mall4cloud_user;
CREATE TABLE IF NOT EXISTS morrow_points_reservation_transfer (
 user_id BIGINT UNSIGNED NOT NULL, source_group VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 target_group VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 reservation_id BIGINT UNSIGNED NOT NULL, created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id,source_group), UNIQUE KEY uq_points_transfer_target(user_id,target_group)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
USE mall4cloud_multishop;
CREATE TABLE IF NOT EXISTS morrow_coupon_reservation_transfer (
 user_id BIGINT UNSIGNED NOT NULL, source_group VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 target_group VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL, request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 reservation_count INT UNSIGNED NOT NULL, created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
 PRIMARY KEY(user_id,source_group), UNIQUE KEY uq_coupon_transfer_target(user_id,target_group)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
