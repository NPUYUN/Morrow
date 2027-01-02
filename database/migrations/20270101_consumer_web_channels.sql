-- Apply before upgrading user/auth. Existing members and sessions have no reliable channel history.
USE mall4cloud_user;
CREATE TABLE IF NOT EXISTS consumer_registration_channel (
  user_id BIGINT NOT NULL,
  channel VARCHAR(8) CHARACTER SET ascii NOT NULL,
  PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

USE mall4cloud_auth;
CREATE TABLE IF NOT EXISTS consumer_login_log (
  login_id BIGINT NOT NULL AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  login_time DATETIME(3) NOT NULL COMMENT 'UTC',
  channel VARCHAR(8) CHARACTER SET ascii NOT NULL,
  peer_ip VARCHAR(45) CHARACTER SET ascii NOT NULL COMMENT 'Address observed by auth, possibly a gateway',
  device_family VARCHAR(16) CHARACTER SET ascii NOT NULL,
  browser VARCHAR(24) CHARACTER SET ascii NOT NULL,
  PRIMARY KEY (login_id),
  KEY idx_consumer_login_time (user_id,login_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
