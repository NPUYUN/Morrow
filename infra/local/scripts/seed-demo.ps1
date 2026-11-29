param([switch] $ResetDemoInventory)

. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv

foreach ($key in @('MORROW_DEMO_PHONE', 'MORROW_TEST_PHONE', 'MORROW_DEMO_USER_ID', 'MORROW_TEST_USER_ID', 'MORROW_DEMO_SHOP_ID', 'MORROW_DEMO_SHOP_USER_ID', 'MORROW_TEST_SHOP_ID', 'MORROW_TEST_SHOP_USER_ID', 'MORROW_TEST_SHOP_AUTH_UID', 'MORROW_DEMO_SPU_ID', 'MORROW_DEMO_SKU_ID')) {
    if ((Get-Item "Env:$key").Value -notmatch '^\d+$') { throw "$key must contain digits only." }
}
if ($env:MORROW_TEST_USERNAME -notmatch '^[A-Za-z0-9_]{4,16}$') { throw 'MORROW_TEST_USERNAME must be 4–16 letters, numbers, or underscores.' }
if ($env:MORROW_DEMO_PASSWORD -notmatch '^(?=.*[A-Za-z])(?=.*\d)[A-Za-z0-9]{6,20}$') {
    throw 'MORROW_DEMO_PASSWORD must follow the consumer 6–20 character alphanumeric rule and include letters and digits.'
}

$python = Get-Command python -ErrorAction SilentlyContinue
if (-not $python) { throw 'Python 3 and the bcrypt package are required. Install infra/local/requirements.txt.' }
try { $bcryptHash = $env:MORROW_DEMO_PASSWORD | & $python.Source -c "import bcrypt,sys; p=sys.stdin.readline().rstrip('\r\n').encode(); print(bcrypt.hashpw(p,bcrypt.gensalt(rounds=10)).decode())" }
catch { throw 'Could not hash the local demo password. Install infra/local/requirements.txt.' }
if ($LASTEXITCODE -ne 0 -or $bcryptHash -notmatch '^\$2[aby]\$') { throw 'Could not create a BCrypt hash for the demo account.' }

$template = Get-Content -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\seed\morrow-demo.sql.template') -Raw
$replacements = @{
    '__DEMO_PHONE__' = $env:MORROW_DEMO_PHONE
    '__TEST_PHONE__' = $env:MORROW_TEST_PHONE
    '__DEMO_USER_ID__' = $env:MORROW_DEMO_USER_ID
    '__TEST_USER_ID__' = $env:MORROW_TEST_USER_ID
    '__TEST_USERNAME__' = $env:MORROW_TEST_USERNAME
    '__DEMO_SHOP_ID__' = $env:MORROW_DEMO_SHOP_ID
    '__DEMO_SHOP_USER_ID__' = $env:MORROW_DEMO_SHOP_USER_ID
    '__TEST_SHOP_ID__' = $env:MORROW_TEST_SHOP_ID
    '__TEST_SHOP_USER_ID__' = $env:MORROW_TEST_SHOP_USER_ID
    '__TEST_SHOP_AUTH_UID__' = $env:MORROW_TEST_SHOP_AUTH_UID
    '__TEST_SHOP_USERNAME__' = $env:MORROW_TEST_SHOP_USERNAME
    '__DEMO_SPU_ID__' = $env:MORROW_DEMO_SPU_ID
    '__DEMO_SKU_ID__' = $env:MORROW_DEMO_SKU_ID
    '__DEMO_BCRYPT__' = ([string]$bcryptHash).Trim()
}
foreach ($key in $replacements.Keys) { $template = $template.Replace($key, $replacements[$key]) }
if ($template -match '__[A-Z0-9_]+__') { throw 'Unexpanded token remains in the rendered local SQL seed.' }
$seedPath = Join-Path $script:MorrowRuntimeRoot 'mysql-seed\demo.sql'
[System.IO.File]::WriteAllText($seedPath, $template, [System.Text.UTF8Encoding]::new($false))

if ($ResetDemoInventory) {
    $skuIds = "$($env:MORROW_DEMO_SKU_ID),9910000000114,9910000000116,9910000000118"
    $spuIds = "$($env:MORROW_DEMO_SPU_ID),9910000000113,9910000000115,9910000000117"
    $guardQuery = "SELECT (SELECT COUNT(*) FROM mall4cloud_order.order_item WHERE spu_id IN ($spuIds)), (SELECT COUNT(*) FROM mall4cloud_product.sku_stock WHERE sku_id IN ($skuIds) AND lock_stock > 0), (SELECT COUNT(*) FROM mall4cloud_product.sku_stock_lock WHERE sku_id IN ($skuIds));"
    $guardResult = Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -N -uroot -e "$1"',
        'sh', $guardQuery
    )
    $guardCounts = ((@($guardResult) -join "`n").Trim() -split '\s+')
    if ($guardCounts.Count -ne 3 -or [long]$guardCounts[0] -ne 0 -or [long]$guardCounts[1] -ne 0 -or [long]$guardCounts[2] -ne 0) {
        throw 'Demo inventory reset refused: existing demo order items or stock reservations were found. Ordinary seed was not changed.'
    }

    $resetSql = @"
UPDATE mall4cloud_product.sku_stock
SET actual_stock = CASE sku_id WHEN $($env:MORROW_DEMO_SKU_ID) THEN 4 WHEN 9910000000114 THEN 4 WHEN 9910000000116 THEN 0 WHEN 9910000000118 THEN 4 END,
    lock_stock = 0,
    stock = CASE sku_id WHEN $($env:MORROW_DEMO_SKU_ID) THEN 4 WHEN 9910000000114 THEN 4 WHEN 9910000000116 THEN 0 WHEN 9910000000118 THEN 4 END
WHERE sku_id IN ($skuIds);
UPDATE mall4cloud_product.spu_extension
SET actual_stock = CASE spu_id WHEN $($env:MORROW_DEMO_SPU_ID) THEN 4 WHEN 9910000000113 THEN 4 WHEN 9910000000115 THEN 0 WHEN 9910000000117 THEN 4 END,
    lock_stock = 0,
    stock = CASE spu_id WHEN $($env:MORROW_DEMO_SPU_ID) THEN 4 WHEN 9910000000113 THEN 4 WHEN 9910000000115 THEN 0 WHEN 9910000000117 THEN 4 END
WHERE spu_id IN ($spuIds);
"@
    Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -e "$1"',
        'sh', $resetSql
    ) | Out-Null
    Write-Output 'Explicit demo inventory reset completed after confirming there are no demo orders or reservations.'
}

# Older seed revisions added one sku_stock row per startup because sku_id is not
# unique in Mall4Cloud's schema. The cart expects selectOne by sku_id. Compact
# only these synthetic demo SKUs, and only when no reservation/order history can
# point at them; keep the newest row and its current stock counters unchanged.
$skuIds = "$($env:MORROW_DEMO_SKU_ID),9910000000114,9910000000116,9910000000118"
$spuIds = "$($env:MORROW_DEMO_SPU_ID),9910000000113,9910000000115,9910000000117"
$duplicateStateSql = @"
SELECT
  (SELECT COUNT(*) FROM (SELECT sku_id FROM mall4cloud_product.sku_stock WHERE sku_id IN ($skuIds) GROUP BY sku_id HAVING COUNT(*) > 1) AS duplicate_skus),
  (SELECT COUNT(*) FROM mall4cloud_product.sku_stock WHERE sku_id IN ($skuIds) AND lock_stock <> 0),
  (SELECT COUNT(*) FROM mall4cloud_product.sku_stock_lock WHERE sku_id IN ($skuIds)),
  (SELECT COUNT(*) FROM mall4cloud_order.order_item WHERE sku_id IN ($skuIds) OR spu_id IN ($spuIds));
"@
$duplicateState = @(
    Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -N -uroot -e "$1"',
        'sh', $duplicateStateSql
    )
) -join " "
$duplicateCounts = $duplicateState.Trim() -split '\s+'
if ($duplicateCounts.Count -ne 4) { throw 'Could not verify demo stock rows, reservations, and order history.' }
$duplicateCount = [long]$duplicateCounts[0]
$reservationCount = [long]$duplicateCounts[1] + [long]$duplicateCounts[2]
$orderCount = [long]$duplicateCounts[3]
if ($duplicateCount -gt 0) {
    if ($reservationCount -gt 0 -or $orderCount -gt 0) {
        throw 'Legacy duplicate demo SKU stock rows were found alongside reservations or orders. No stock rows were removed; inspect the demo inventory before continuing.'
    }
    $deduplicateSql = @"
USE mall4cloud_product;
CREATE TEMPORARY TABLE morrow_demo_stock_keep AS
SELECT sku_id, MAX(stock_id) AS keep_stock_id
FROM mall4cloud_product.sku_stock
WHERE sku_id IN ($skuIds)
GROUP BY sku_id;
DELETE FROM mall4cloud_product.sku_stock
WHERE sku_id IN ($skuIds)
  AND stock_id NOT IN (SELECT keep_stock_id FROM morrow_demo_stock_keep)
  AND lock_stock = 0
  AND NOT EXISTS (
    SELECT 1 FROM mall4cloud_product.sku_stock_lock AS stock_lock
    WHERE stock_lock.sku_id = mall4cloud_product.sku_stock.sku_id
  )
  AND NOT EXISTS (
    SELECT 1 FROM mall4cloud_order.order_item AS order_item
    WHERE order_item.sku_id = mall4cloud_product.sku_stock.sku_id OR order_item.spu_id IN ($spuIds)
  );
DROP TEMPORARY TABLE morrow_demo_stock_keep;
"@
    Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -e "$1"',
        'sh', $deduplicateSql
    ) | Out-Null
    $remainingDuplicates = Invoke-MorrowCompose -ComposeArgs @(
        'exec', '-T', 'mysql', 'sh', '-c',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -N -uroot -e "$1"',
        'sh', "SELECT COUNT(*) FROM (SELECT sku_id FROM mall4cloud_product.sku_stock WHERE sku_id IN ($skuIds) GROUP BY sku_id HAVING COUNT(*) > 1) AS duplicate_skus;"
    )
    if ([long](@($remainingDuplicates)[-1]) -ne 0) {
        throw 'Legacy duplicate demo SKU stock rows remain. The newest counters were preserved; inspect the affected rows before continuing.'
    }
    Write-Output 'Removed legacy duplicate demo stock rows after checking there were no reservations or order history; retained current stock counters.'
}

function Clear-MorrowDemoCaches {
    $shopIds = @('0', [string]$env:MORROW_DEMO_SHOP_ID)
    $shopIds += [string]$env:MORROW_TEST_SHOP_ID
    $parentIds = @('0', '9910000001101', '9910000001102', '9910000001105', '9910000001201', '9910000001301')
    $spuIds = @([string]$env:MORROW_DEMO_SPU_ID, '9910000000113', '9910000000115', '9910000000117')
    $skuIds = @([string]$env:MORROW_DEMO_SKU_ID, '9910000000114', '9910000000116', '9910000000118')
    $cacheKeys = @(
        'mall4cloud_multishop:hot_search_list::0',
        'mall4cloud_multishop:index_img::0'
    )
    foreach ($shopId in $shopIds) {
        $cacheKeys += "mall4cloud_multishop:shop_detail:getById:::$shopId"
        $cacheKeys += "mall4cloud_product:category_list_all_of_shop:shopId:::$shopId"
        foreach ($parentId in $parentIds) {
            $cacheKeys += "mall4cloud_product:category_list:::$shopId`:$parentId"
            $cacheKeys += "mall4cloud_product:category_list:shopIdAndParentId:::$shopId`:$parentId"
        }
    }
    foreach ($spuId in $spuIds) {
        $cacheKeys += "mall4cloud_product:spu:::$spuId"
        $cacheKeys += "mall4cloud_product:spu_extension:::$spuId"
        $cacheKeys += "mall4cloud_product:sku_list:::$spuId"
        $cacheKeys += "mall4cloud_product:sku_of_spu_detail_list:::$spuId"
    }
    foreach ($skuId in $skuIds) { $cacheKeys += "mall4cloud_product:sku:by_id:::$skuId" }
    $redisArgs = @('exec', '-T', 'redis', 'sh', '-c', 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli DEL "$@"', 'sh') + $cacheKeys
    Invoke-MorrowCompose -ComposeArgs $redisArgs | Out-Null
}

Clear-MorrowDemoCaches
Invoke-MorrowCompose -ComposeArgs @('exec', '-T', 'mysql', 'sh', '-c', 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot < /morrow-seed/mysql-users.sql')
Invoke-MorrowCompose -ComposeArgs @('exec', '-T', 'mysql', 'sh', '-c', 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot < /morrow-seed/demo.sql')
Clear-MorrowDemoCaches
Write-Output 'Seeded two synthetic phone consumers, two tradeable demo shops, seller accounts, addresses, taxonomy, and four products.'
