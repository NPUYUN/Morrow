USE mall4cloud_order;
CREATE TABLE IF NOT EXISTS order_replacement_item_snapshot LIKE order_item_settlement_snapshot;
ALTER TABLE order_replacement_item_snapshot DROP PRIMARY KEY,ADD PRIMARY KEY(quote_id,order_item_id);
CREATE TABLE IF NOT EXISTS order_replacement_marketing_allocation LIKE order_item_marketing_allocation;
ALTER TABLE order_replacement_marketing_allocation DROP PRIMARY KEY,ADD PRIMARY KEY(quote_id,order_item_id);
CREATE OR REPLACE VIEW effective_order_item_settlement_snapshot AS
 SELECT h.* FROM order_replacement_item_snapshot h JOIN order_replacement_settlement_snapshot s ON s.order_id=h.order_id AND s.quote_id=h.quote_id
 WHERE NOT EXISTS(SELECT 1 FROM order_replacement_settlement_snapshot newer WHERE newer.order_id=s.order_id AND newer.snapshot_id>s.snapshot_id)
 UNION ALL SELECT original.* FROM order_item_settlement_snapshot original WHERE NOT EXISTS(SELECT 1 FROM order_replacement_settlement_snapshot s WHERE s.order_id=original.order_id);
CREATE OR REPLACE VIEW effective_order_item_marketing_allocation AS
 SELECT h.* FROM order_replacement_marketing_allocation h JOIN order_replacement_settlement_snapshot s ON s.order_id=h.order_id AND s.quote_id=h.quote_id
 WHERE NOT EXISTS(SELECT 1 FROM order_replacement_settlement_snapshot newer WHERE newer.order_id=s.order_id AND newer.snapshot_id>s.snapshot_id)
 UNION ALL SELECT original.* FROM order_item_marketing_allocation original WHERE NOT EXISTS(SELECT 1 FROM order_replacement_settlement_snapshot s WHERE s.order_id=original.order_id);
