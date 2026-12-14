-- Infrastructure-owned migration journal. This does not alter domain data.
-- Migration SQL remains immutable after a successful apply; the runner stores
-- the source checksum and refuses a same-id file with different contents.
CREATE TABLE IF NOT EXISTS `mall4cloud_platform`.`morrow_schema_history` (
  `migration_id` VARCHAR(191) NOT NULL,
  `checksum_sha256` CHAR(64) NOT NULL,
  `applied_at_utc` TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  `source_commit` VARCHAR(40) NOT NULL,
  PRIMARY KEY (`migration_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
