-- Management catalog form contract; existing IDs, catalog relationships and product snapshots are retained.
USE mall4cloud_product;

SET @morrow_catalog_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='category' AND column_name='version')=0, 'ALTER TABLE `category` ADD COLUMN `version` INT UNSIGNED NOT NULL DEFAULT 1', 'SELECT 1');
PREPARE morrow_catalog_stmt FROM @morrow_catalog_ddl;
EXECUTE morrow_catalog_stmt;
DEALLOCATE PREPARE morrow_catalog_stmt;

SET @morrow_catalog_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='category' AND column_name='img_file_id')=0, 'ALTER TABLE `category` ADD COLUMN `img_file_id` BIGINT UNSIGNED NULL', 'SELECT 1');
PREPARE morrow_catalog_stmt FROM @morrow_catalog_ddl;
EXECUTE morrow_catalog_stmt;
DEALLOCATE PREPARE morrow_catalog_stmt;

SET @morrow_catalog_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='category' AND column_name='img_owner_user_id')=0, 'ALTER TABLE `category` ADD COLUMN `img_owner_user_id` BIGINT UNSIGNED NULL', 'SELECT 1');
PREPARE morrow_catalog_stmt FROM @morrow_catalog_ddl;
EXECUTE morrow_catalog_stmt;
DEALLOCATE PREPARE morrow_catalog_stmt;

SET @morrow_catalog_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='brand' AND column_name='version')=0, 'ALTER TABLE `brand` ADD COLUMN `version` INT UNSIGNED NOT NULL DEFAULT 1', 'SELECT 1');
PREPARE morrow_catalog_stmt FROM @morrow_catalog_ddl;
EXECUTE morrow_catalog_stmt;
DEALLOCATE PREPARE morrow_catalog_stmt;

SET @morrow_catalog_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='brand' AND column_name='logo_file_id')=0, 'ALTER TABLE `brand` ADD COLUMN `logo_file_id` BIGINT UNSIGNED NULL', 'SELECT 1');
PREPARE morrow_catalog_stmt FROM @morrow_catalog_ddl;
EXECUTE morrow_catalog_stmt;
DEALLOCATE PREPARE morrow_catalog_stmt;

SET @morrow_catalog_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='brand' AND column_name='logo_owner_user_id')=0, 'ALTER TABLE `brand` ADD COLUMN `logo_owner_user_id` BIGINT UNSIGNED NULL', 'SELECT 1');
PREPARE morrow_catalog_stmt FROM @morrow_catalog_ddl;
EXECUTE morrow_catalog_stmt;
DEALLOCATE PREPARE morrow_catalog_stmt;

SET @morrow_catalog_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='attr' AND column_name='version')=0, 'ALTER TABLE `attr` ADD COLUMN `version` INT UNSIGNED NOT NULL DEFAULT 1', 'SELECT 1');
PREPARE morrow_catalog_stmt FROM @morrow_catalog_ddl;
EXECUTE morrow_catalog_stmt;
DEALLOCATE PREPARE morrow_catalog_stmt;

SET @morrow_catalog_ddl = IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='attr' AND column_name='status')=0, 'ALTER TABLE `attr` ADD COLUMN `status` TINYINT UNSIGNED NOT NULL DEFAULT 1', 'SELECT 1');
PREPARE morrow_catalog_stmt FROM @morrow_catalog_ddl;
EXECUTE morrow_catalog_stmt;
DEALLOCATE PREPARE morrow_catalog_stmt;

-- Expand only the fields that the frozen forms allow; no data or inventory is rewritten.
ALTER TABLE category MODIFY COLUMN name VARCHAR(255) NULL;
ALTER TABLE attr MODIFY COLUMN name VARCHAR(100) NULL;
ALTER TABLE attr_value MODIFY COLUMN value VARCHAR(100) NULL;
ALTER TABLE brand MODIFY COLUMN img_url VARCHAR(2048) NOT NULL DEFAULT '';
ALTER TABLE category MODIFY COLUMN img_url VARCHAR(2048) NULL;
