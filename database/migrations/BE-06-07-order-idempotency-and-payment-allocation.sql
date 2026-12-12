-- Upgrade an environment where BE-06-order.sql has already been applied.
-- Run the preflight queries first. Resolve duplicate quote claims only after checking
-- their submission result and order state; do not delete PROCESSING rows blindly.
USE mall4cloud_order;

SELECT user_id, quote_id, COUNT(*) AS duplicate_claims
FROM checkout_submission
GROUP BY user_id, quote_id
HAVING COUNT(*) > 1;

-- A quote can have at most one canonical submission key. The unique key is the
-- database-level guard against concurrent same-quote/different-key submissions.
ALTER TABLE checkout_submission
  ADD UNIQUE KEY uk_checkout_submission_quote (user_id, quote_id);

-- Existing rows remain NULL because BE-06 did not persist per-child allocations.
-- New groups populate this value from the quote snapshot and use it as actualTotal.
ALTER TABLE checkout_payment_group_order
  ADD COLUMN payable_fee BIGINT NULL COMMENT 'Authoritative child-order payment allocation in CNY fen';
