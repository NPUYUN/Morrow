-- Upgrade an environment where BE-06-payment.sql has already been applied.
-- Verify provider state for duplicate open attempts before applying the unique index;
-- PENDING/UNKNOWN must never be auto-closed just to make this migration pass.
USE mall4cloud_payment;

SELECT payment_group_id, COUNT(*) AS open_attempts
FROM checkout_payment_attempt
WHERE status IN ('PENDING', 'PROCESSING', 'UNKNOWN')
GROUP BY payment_group_id
HAVING COUNT(*) > 1;

-- MySQL permits multiple NULL values in a unique index. Only unresolved attempts
-- receive the group's key, making the DB itself serialize different-key attempts.
ALTER TABLE checkout_payment_attempt
  ADD COLUMN open_group_id CHAR(36)
    GENERATED ALWAYS AS (
      CASE WHEN status IN ('PENDING', 'PROCESSING', 'UNKNOWN') THEN payment_group_id ELSE NULL END
    ) STORED,
  ADD UNIQUE KEY uk_checkout_attempt_one_open_group (open_group_id);
