USE mall4cloud_user;
SET @morrow_address_ddl = IF(
  EXISTS(SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user_addr' AND column_name='version'),
  'SELECT 1', 'ALTER TABLE user_addr ADD COLUMN version BIGINT NOT NULL DEFAULT 1');
PREPARE morrow_address_statement FROM @morrow_address_ddl;
EXECUTE morrow_address_statement;
DEALLOCATE PREPARE morrow_address_statement;
