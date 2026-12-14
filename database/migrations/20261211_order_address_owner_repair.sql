SET NAMES utf8mb4;
USE mall4cloud_order;
-- Repair only missing snapshot owners with an unambiguous persisted order owner.
-- Address text, order state, financial records and inventory remain untouched.
UPDATE order_addr a
JOIN (SELECT order_addr_id,MIN(user_id) AS owner_id FROM `order`
      WHERE order_addr_id IS NOT NULL AND user_id IS NOT NULL
      GROUP BY order_addr_id HAVING COUNT(DISTINCT user_id)=1) owned
  ON owned.order_addr_id=a.order_addr_id
SET a.user_id=owned.owner_id WHERE a.user_id IS NULL;
