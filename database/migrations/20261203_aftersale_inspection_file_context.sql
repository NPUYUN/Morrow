-- Merchant return-inspection uploads need an immutable aftersale context.
-- Existing assets intentionally retain NULL context_id and are not eligible for this scene.
USE mall4cloud_biz;
SET @morrow_schema = DATABASE();

SELECT COUNT(*) INTO @morrow_has_context_column
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA=@morrow_schema AND TABLE_NAME='morrow_file_asset' AND COLUMN_NAME='context_id';
SET @morrow_ddl = IF(@morrow_has_context_column=0,
  'ALTER TABLE morrow_file_asset ADD COLUMN context_id VARCHAR(20) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER scene',
  'SELECT 1');
PREPARE morrow_stmt FROM @morrow_ddl;
EXECUTE morrow_stmt;
DEALLOCATE PREPARE morrow_stmt;

SELECT COUNT(*) INTO @morrow_has_context_index
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA=@morrow_schema AND TABLE_NAME='morrow_file_asset' AND INDEX_NAME='idx_morrow_file_context';
SET @morrow_ddl = IF(@morrow_has_context_index=0,
  'CREATE INDEX idx_morrow_file_context ON morrow_file_asset(scene,context_id,status,file_id)',
  'SELECT 1');
PREPARE morrow_stmt FROM @morrow_ddl;
EXECUTE morrow_stmt;
DEALLOCATE PREPARE morrow_stmt;

-- Refund dispatch belongs to the order database, not the file-service database.
USE mall4cloud_order;
SET @morrow_schema = DATABASE();
SELECT COUNT(*) INTO @morrow_has_global_xid
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA=@morrow_schema AND TABLE_NAME='order_aftersale_refund_outbox' AND COLUMN_NAME='global_xid';
SET @morrow_ddl = IF(@morrow_has_global_xid=0,
  'ALTER TABLE order_aftersale_refund_outbox ADD COLUMN global_xid CHAR(128) CHARACTER SET ascii COLLATE ascii_bin NULL AFTER status',
  'SELECT 1');
PREPARE morrow_stmt FROM @morrow_ddl;
EXECUTE morrow_stmt;
DEALLOCATE PREPARE morrow_stmt;

SELECT COUNT(*) INTO @morrow_has_global_xid_index
FROM information_schema.STATISTICS
WHERE TABLE_SCHEMA=@morrow_schema AND TABLE_NAME='order_aftersale_refund_outbox' AND INDEX_NAME='idx_order_aftersale_outbox_global';
SET @morrow_ddl = IF(@morrow_has_global_xid_index=0,
  'CREATE INDEX idx_order_aftersale_outbox_global ON order_aftersale_refund_outbox(status,global_xid,next_attempt_at)',
  'SELECT 1');
PREPARE morrow_stmt FROM @morrow_ddl;
EXECUTE morrow_stmt;
DEALLOCATE PREPARE morrow_stmt;
