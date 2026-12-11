USE mall4cloud_multishop;

CREATE TABLE IF NOT EXISTS `morrow_shop_service_policy` (
  `shop_id` BIGINT NOT NULL,
  `seven_day_enabled` TINYINT(1) NOT NULL DEFAULT 0,
  `invoice_request_enabled` TINYINT(1) NOT NULL DEFAULT 0,
  `customer_service_hours` VARCHAR(100) NOT NULL DEFAULT '',
  `version` INT NOT NULL DEFAULT 1,
  `updated_by` BIGINT NOT NULL,
  `updated_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`shop_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
