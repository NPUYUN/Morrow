. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv

foreach ($key in @('MORROW_DEMO_PHONE', 'MORROW_DEMO_USER_ID', 'MORROW_TEST_USER_ID', 'MORROW_DEMO_SHOP_ID', 'MORROW_DEMO_SHOP_USER_ID', 'MORROW_DEMO_SPU_ID', 'MORROW_DEMO_SKU_ID')) {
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
    '__DEMO_USER_ID__' = $env:MORROW_DEMO_USER_ID
    '__TEST_USER_ID__' = $env:MORROW_TEST_USER_ID
    '__TEST_USERNAME__' = $env:MORROW_TEST_USERNAME
    '__DEMO_SHOP_ID__' = $env:MORROW_DEMO_SHOP_ID
    '__DEMO_SHOP_USER_ID__' = $env:MORROW_DEMO_SHOP_USER_ID
    '__DEMO_SPU_ID__' = $env:MORROW_DEMO_SPU_ID
    '__DEMO_SKU_ID__' = $env:MORROW_DEMO_SKU_ID
    '__DEMO_BCRYPT__' = ([string]$bcryptHash).Trim()
}
foreach ($key in $replacements.Keys) { $template = $template.Replace($key, $replacements[$key]) }
if ($template -match '__[A-Z0-9_]+__') { throw 'Unexpanded token remains in the rendered local SQL seed.' }
$seedPath = Join-Path $script:MorrowRuntimeRoot 'mysql-seed\demo.sql'
[System.IO.File]::WriteAllText($seedPath, $template, [System.Text.UTF8Encoding]::new($false))

function Clear-MorrowDemoCaches {
    $shopIds = @('0', [string]$env:MORROW_DEMO_SHOP_ID)
    $parentIds = @('0', '9910000001101', '9910000001102', '9910000001105', '9910000001201')
    $spuIds = @([string]$env:MORROW_DEMO_SPU_ID, '9910000000113', '9910000000115', '9910000000117')
    $skuIds = @([string]$env:MORROW_DEMO_SKU_ID, '9910000000114', '9910000000116', '9910000000118')
    $cacheKeys = @(
        'mall4cloud_multishop:hot_search_list::0',
        'mall4cloud_multishop:index_img::0',
        "mall4cloud_multishop:shop_detail:getById:::$($env:MORROW_DEMO_SHOP_ID)"
    )
    foreach ($shopId in $shopIds) {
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
Write-Output "Seeded synthetic phone consumer $env:MORROW_DEMO_PHONE, username-based API harness, seller, taxonomy, and four products."
