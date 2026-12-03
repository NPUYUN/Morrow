. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
. (Join-Path $PSScriptRoot 'recovery-schema.ps1')

$migrationFiles = @(
    '20261128_auth_phone_username_unique.sql',
    '20261129_product_stock_permissions.sql',
    '20261129_dashboard_permissions.sql',
    'BE-06-order.sql',
    'BE-06-payment.sql'
)
foreach ($name in $migrationFiles) {
    $containerPath = "/morrow-seed/migrations/$name"
    Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot < "$1"',
        'sh', $containerPath
    )
    Write-Output "Applied or verified database migration $name."
}

$orderShape = Get-MorrowMysqlQueryResult @"
SELECT
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_order' AND table_name='checkout_submission' AND index_name='uk_checkout_submission_quote'),
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_order' AND table_name='checkout_submission' AND index_name='uk_checkout_submission_quote' AND non_unique=0 AND ((seq_in_index=1 AND column_name='user_id') OR (seq_in_index=2 AND column_name='quote_id'))),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_order' AND table_name='checkout_payment_group_order' AND column_name='payable_fee');
"@
$orderIndexColumns = [int]$orderShape[0]
$orderIndexMatch = [int]$orderShape[1]
$orderAllocationColumn = [int]$orderShape[2]
if ($orderIndexColumns -eq 0 -and $orderAllocationColumn -eq 0) {
    $duplicates = Get-MorrowMysqlQueryResult "SELECT COUNT(*) FROM (SELECT user_id,quote_id FROM mall4cloud_order.checkout_submission GROUP BY user_id,quote_id HAVING COUNT(*)>1) AS duplicate_claims;"
    $duplicateCount = [int]::Parse(([string]$duplicates[0]).Trim())
    if ($duplicateCount -gt 0) {
        throw 'BE-06-07 order migration stopped before DDL: duplicate quote claims exist in checkout_submission. Review query results manually; no rows were deleted.'
    }
    Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot < "$1"',
        'sh', '/morrow-seed/migrations/BE-06-07-order-idempotency-and-payment-allocation.sql'
    ) | Out-Null
    Write-Output 'Applied BE-06-07 order idempotency and payment allocation migration.'
} elseif ($orderIndexColumns -eq 2 -and $orderIndexMatch -eq 2 -and $orderAllocationColumn -eq 1) {
    Write-Output 'BE-06-07 order migration is already present; no DDL was repeated.'
} else {
    throw 'BE-06-07 order migration is partially present or has a conflicting index definition. Existing rows were preserved; inspect checkout_submission and checkout_payment_group_order before manual completion.'
}

$paymentShape = Get-MorrowMysqlQueryResult @"
SELECT
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND index_name='uk_checkout_attempt_one_open_group'),
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND index_name='uk_checkout_attempt_one_open_group' AND non_unique=0 AND seq_in_index=1 AND column_name='open_group_id'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND column_name='open_group_id');
"@
$paymentIndexColumns = [int]$paymentShape[0]
$paymentIndexMatch = [int]$paymentShape[1]
$paymentOpenGroupColumn = [int]$paymentShape[2]
if ($paymentIndexColumns -eq 0 -and $paymentOpenGroupColumn -eq 0) {
    $duplicates = Get-MorrowMysqlQueryResult "SELECT COUNT(*) FROM (SELECT payment_group_id FROM mall4cloud_payment.checkout_payment_attempt WHERE status IN ('PENDING','PROCESSING','UNKNOWN') GROUP BY payment_group_id HAVING COUNT(*)>1) AS open_attempt_conflicts;"
    $duplicateCount = [int]::Parse(([string]$duplicates[0]).Trim())
    if ($duplicateCount -gt 0) {
        throw 'BE-06-07 payment migration stopped before DDL: groups with multiple unresolved attempts exist. Verify provider state; no attempts were changed.'
    }
    Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot < "$1"',
        'sh', '/morrow-seed/migrations/BE-06-07-payment-one-open-attempt.sql'
    ) | Out-Null
    Write-Output 'Applied BE-06-07 payment open-attempt migration.'
} elseif ($paymentIndexColumns -eq 1 -and $paymentIndexMatch -eq 1 -and $paymentOpenGroupColumn -eq 1) {
    Write-Output 'BE-06-07 payment migration is already present; no DDL was repeated.'
} else {
    throw 'BE-06-07 payment migration is partially present or has a conflicting index definition. Existing attempts were preserved; inspect checkout_payment_attempt before manual completion.'
}

# BE-06-08 contains ALTER statements that are intentionally not hidden behind
# destructive retries. Apply only from the complete BE-06-07 shape, recognize
# the complete upgraded shape on subsequent starts, and stop on partial drift.
$recoveryShape = Get-MorrowMysqlQueryResult @"
SELECT
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_order' AND table_name='order' AND column_name='version'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_order' AND table_name='checkout_payment_group' AND column_name='trade_id'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_order' AND table_name='checkout_payment_group' AND column_name='trade_id' AND is_nullable='NO'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND column_name='operation_path'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND column_name='mode'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND column_name='open_group_id' AND extra LIKE '%STORED GENERATED%' AND generation_expression LIKE '%status%'),
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND index_name='uk_checkout_attempt_request' AND non_unique=0 AND seq_in_index=1 AND column_name='user_id'),
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND index_name='uk_checkout_attempt_request' AND non_unique=0 AND seq_in_index=2 AND column_name='operation_path'),
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND index_name='uk_checkout_attempt_request' AND non_unique=0 AND seq_in_index=3 AND column_name='idempotency_key'),
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND index_name='uk_checkout_attempt_one_open_group' AND non_unique=0 AND seq_in_index=1 AND column_name='open_group_id'),
  (SELECT COUNT(*) FROM information_schema.tables WHERE (table_schema='mall4cloud_order' AND table_name IN ('checkout_order_operation','checkout_trade')) OR (table_schema='mall4cloud_payment' AND table_name IN ('checkout_payment_fence','checkout_payment_operation','checkout_refund_intent','checkout_payment_event','checkout_inside_nonce'))),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND column_name='open_group_id' AND extra NOT LIKE '%GENERATED%'),
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND index_name='uk_checkout_attempt_request' AND non_unique=0 AND seq_in_index=2 AND column_name='idempotency_key'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_order' AND table_name='order' AND column_name='version' AND data_type='int' AND is_nullable='YES'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_order' AND table_name='order' AND column_name='version' AND data_type IN ('int','bigint') AND is_nullable='NO' AND column_default='1'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND column_name='open_group_id' AND extra LIKE '%STORED GENERATED%' AND generation_expression LIKE '%status%' AND generation_expression NOT LIKE '%CREATING%'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND column_name='open_group_id' AND extra LIKE '%STORED GENERATED%' AND generation_expression LIKE '%CREATING%'),
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND index_name='uk_checkout_attempt_request');
"@
$shape = @($recoveryShape | ForEach-Object { [int]::Parse(([string]$_).Trim()) })
$recoveryState = Get-MorrowRecoverySchemaState -Shape $shape
$recoveryComplete = $recoveryState -eq 'complete'
$recoveryFresh = $recoveryState -eq 'fresh'
if ($recoveryComplete) {
    Write-Output 'BE-06-08 transaction recovery migration is already present; no DDL was repeated.'
} elseif ($recoveryFresh) {
    $openConflicts = Get-MorrowMysqlQueryResult "SELECT COUNT(*) FROM (SELECT payment_group_id FROM mall4cloud_payment.checkout_payment_attempt WHERE status IN ('CREATING','PENDING','PROCESSING','UNKNOWN') GROUP BY payment_group_id HAVING COUNT(*)>1) AS unresolved_attempt_conflicts;"
    if ([int]$openConflicts[0] -gt 0) {
        throw 'BE-06-08 stopped before DDL: duplicate unresolved payment attempts exist. Verify provider state; no attempts were changed.'
    }
    Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot < "$1"',
        'sh', '/morrow-seed/migrations/BE-06-08-transaction-recovery.sql'
    ) | Out-Null
    $verifiedShape = Get-MorrowMysqlQueryResult @"
SELECT
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_order' AND table_name='order' AND column_name='version'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_order' AND table_name='checkout_payment_group' AND column_name='trade_id' AND is_nullable='NO'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND column_name='operation_path'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND column_name='mode'),
  (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema='mall4cloud_payment' AND table_name='checkout_payment_attempt' AND column_name='open_group_id' AND extra LIKE '%STORED GENERATED%' AND generation_expression LIKE '%status%');
"@
    if ($verifiedShape.Count -ne 5 -or @($verifiedShape | ForEach-Object { [int]::Parse(([string]$_).Trim()) } | Where-Object { $_ -ne 1 }).Count -gt 0) {
        throw 'BE-06-08 DDL returned, but its required columns did not verify. Preserve existing data and inspect the migration state before retrying.'
    }
    Write-Output 'Applied and verified BE-06-08 transaction recovery migration.'
} else {
    throw 'BE-06-08 transaction recovery migration is partially present or has a conflicting definition. No BE-06-08 DDL was run; inspect order.version, checkout_payment_group.trade_id and checkout_payment_attempt before recovery.'
}

# Merchant v0.7 upgrades depend on the complete order recovery shape above.
# These migrations guard their additive DDL and preserve existing stock/orders.
foreach ($name in @(
    '20261130_product_review_state.sql',
    '20261130_merchant_order_shipping.sql',
    '20261130_merchant_employee_status_admin_guard.sql',
    '20261130_rbac_session_permissions.sql',
    '20261130_product_v1_permissions.sql',
    '20261130_biz_file_asset_service.sql',
    '20261130_order_after_sale_settlement.sql',
    '20261130_consumer_review_tables.sql',
    '20261130_consumer_review_leaf_segment.sql',
    '20261130_order_aftersale_leaf_segment.sql',
    '20261201_consumer_registration_consent.sql', '20261202_consumer_address_version.sql', '20261202_area_reference_encoding.sql',
    '20261202_order_merchant_aftersale.sql', '20261202_payment_aftersale_refunds.sql',
    '20261202_consumer_review_moderation.sql', '20261202_aftersale_review_permissions.sql',
    '20261203_aftersale_inspection_file_context.sql',
    '20261203_consumer_review_merchant_reply_idempotency.sql'
)) {
    Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot < "$1"',
        'sh', "/morrow-seed/migrations/$name"
    )
    Write-Output "Applied or verified database migration $name."
}
