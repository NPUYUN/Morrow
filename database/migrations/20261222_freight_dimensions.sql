USE mall4cloud_multishop;

SET @measurement_ddl := IF(
  EXISTS (SELECT 1 FROM information_schema.columns
          WHERE table_schema=DATABASE() AND table_name='morrow_shop_freight_rule' AND column_name='measurement_json'),
  'SELECT 1',
  'ALTER TABLE morrow_shop_freight_rule ADD COLUMN measurement_json JSON NULL AFTER regions_json'
);
PREPARE measurement_stmt FROM @measurement_ddl;
EXECUTE measurement_stmt;
DEALLOCATE PREPARE measurement_stmt;
