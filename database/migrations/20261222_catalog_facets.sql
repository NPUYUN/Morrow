USE mall4cloud_product;

SET @catalog_ddl := IF(
  EXISTS (SELECT 1 FROM information_schema.columns
          WHERE table_schema=DATABASE() AND table_name='spu' AND column_name='origin_place'),
  'SELECT 1',
  'ALTER TABLE spu ADD COLUMN origin_place VARCHAR(80) NULL COMMENT ''Optional product origin'''
);
PREPARE catalog_stmt FROM @catalog_ddl;
EXECUTE catalog_stmt;
DEALLOCATE PREPARE catalog_stmt;

SET @catalog_ddl := IF(
  EXISTS (SELECT 1 FROM information_schema.columns
          WHERE table_schema=DATABASE() AND table_name='spu' AND column_name='launch_date'),
  'SELECT 1',
  'ALTER TABLE spu ADD COLUMN launch_date DATE NULL COMMENT ''Optional product launch date'''
);
PREPARE catalog_stmt FROM @catalog_ddl;
EXECUTE catalog_stmt;
DEALLOCATE PREPARE catalog_stmt;
