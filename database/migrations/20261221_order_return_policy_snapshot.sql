USE mall4cloud_order;

ALTER TABLE order_item_settlement_snapshot
  ADD COLUMN return_policy_snapshot_json JSON NULL AFTER source;

ALTER TABLE order_replacement_item_snapshot
  ADD COLUMN return_policy_snapshot_json JSON NULL AFTER source;

CREATE OR REPLACE VIEW effective_order_item_settlement_snapshot AS
 SELECT h.* FROM order_replacement_item_snapshot h
 JOIN order_replacement_settlement_snapshot s ON s.order_id=h.order_id AND s.quote_id=h.quote_id
 WHERE NOT EXISTS(
   SELECT 1 FROM order_replacement_settlement_snapshot newer
   WHERE newer.order_id=s.order_id AND newer.snapshot_id>s.snapshot_id
 )
 UNION ALL
 SELECT original.* FROM order_item_settlement_snapshot original
 WHERE NOT EXISTS(
   SELECT 1 FROM order_replacement_settlement_snapshot s
   WHERE s.order_id=original.order_id
 );
