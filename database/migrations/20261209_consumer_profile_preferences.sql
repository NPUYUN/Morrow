USE mall4cloud_user;

CREATE TABLE IF NOT EXISTS consumer_profile (
    user_id BIGINT NOT NULL,
    gender VARCHAR(16) NOT NULL DEFAULT 'UNDISCLOSED',
    birthday DATE NULL,
    email VARCHAR(254) NOT NULL DEFAULT '',
    avatar_file_id BIGINT NULL,
    avatar_url VARCHAR(2048) NULL,
    version INT NOT NULL DEFAULT 1,
    PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS consumer_notification_preference (
    user_id BIGINT NOT NULL,
    site_messages BOOLEAN NOT NULL DEFAULT TRUE,
    sms_expiry_reminder BOOLEAN NOT NULL DEFAULT FALSE,
    wechat_expiry_reminder BOOLEAN NOT NULL DEFAULT FALSE,
    version INT NOT NULL DEFAULT 1,
    PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
