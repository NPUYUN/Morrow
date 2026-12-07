. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
if ($env:CANAL_PASSWORD.Length -gt 32) { throw 'CANAL_PASSWORD must be at most 32 characters for Canal 1.1.7 replication registration.' }

$mysqlInit = Join-Path $script:MorrowRuntimeRoot 'mysql-init'
$mysqlSeed = Join-Path $script:MorrowRuntimeRoot 'mysql-seed'
$mysqlMigrations = Join-Path $mysqlSeed 'migrations'
$canalExample = Join-Path $script:MorrowRuntimeRoot 'canal\conf\example'
New-Item -ItemType Directory -Force -Path $mysqlInit, $mysqlSeed, $mysqlMigrations, $canalExample | Out-Null

[System.IO.File]::WriteAllText((Join-Path $script:MorrowRuntimeRoot 'java.hosts'), "127.0.0.1 host.docker.internal`n", [System.Text.UTF8Encoding]::new($false))

Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\mall4cloud-all.sql') -Destination (Join-Path $mysqlInit '10-mall4cloud.sql') -Force
Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\upstream-middleware\mall4cloud_nacos.sql') -Destination (Join-Path $mysqlInit '20-nacos.sql') -Force
Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\upstream-middleware\mall4cloud_seata.sql') -Destination (Join-Path $mysqlInit '21-seata.sql') -Force
Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\migrations\20261128_auth_phone_username_unique.sql') -Destination (Join-Path $mysqlMigrations '20261128_auth_phone_username_unique.sql') -Force
Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\migrations\20261129_product_stock_permissions.sql') -Destination (Join-Path $mysqlMigrations '20261129_product_stock_permissions.sql') -Force
Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\migrations\20261129_dashboard_permissions.sql') -Destination (Join-Path $mysqlMigrations '20261129_dashboard_permissions.sql') -Force
Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\migrations\BE-06-order.sql') -Destination (Join-Path $mysqlMigrations 'BE-06-order.sql') -Force
Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\migrations\BE-06-payment.sql') -Destination (Join-Path $mysqlMigrations 'BE-06-payment.sql') -Force
Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\migrations\BE-06-07-order-idempotency-and-payment-allocation.sql') -Destination (Join-Path $mysqlMigrations 'BE-06-07-order-idempotency-and-payment-allocation.sql') -Force
Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\migrations\BE-06-07-payment-one-open-attempt.sql') -Destination (Join-Path $mysqlMigrations 'BE-06-07-payment-one-open-attempt.sql') -Force
Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\migrations\BE-06-08-transaction-recovery.sql') -Destination (Join-Path $mysqlMigrations 'BE-06-08-transaction-recovery.sql') -Force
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
    Copy-Item -LiteralPath (Join-Path $script:MorrowRepoRoot "database\migrations\$name") -Destination (Join-Path $mysqlMigrations $name) -Force
}

$schemaNames = @('mall4cloud_auth', 'mall4cloud_biz', 'mall4cloud_leaf', 'mall4cloud_multishop', 'mall4cloud_nacos', 'mall4cloud_order', 'mall4cloud_payment', 'mall4cloud_platform', 'mall4cloud_product', 'mall4cloud_rbac', 'mall4cloud_seata', 'mall4cloud_user')
$grantLines = @(
    "CREATE USER IF NOT EXISTS '$env:MYSQL_APP_USER'@'%' IDENTIFIED BY '$env:MYSQL_APP_PASSWORD';",
    "ALTER USER '$env:MYSQL_APP_USER'@'%' IDENTIFIED BY '$env:MYSQL_APP_PASSWORD';"
)
foreach ($schema in $schemaNames) { $grantLines += "GRANT ALL PRIVILEGES ON $schema.* TO '$env:MYSQL_APP_USER'@'%';" }
$grantLines += @(
    "CREATE USER IF NOT EXISTS '$env:CANAL_USER'@'%' IDENTIFIED BY '$env:CANAL_PASSWORD';",
    "ALTER USER '$env:CANAL_USER'@'%' IDENTIFIED BY '$env:CANAL_PASSWORD';",
    "GRANT SELECT, REPLICATION SLAVE, REPLICATION CLIENT ON *.* TO '$env:CANAL_USER'@'%';",
    'FLUSH PRIVILEGES;'
)
$grantFile = Join-Path $mysqlSeed 'mysql-users.sql'
[System.IO.File]::WriteAllText($grantFile, ($grantLines -join "`n"), [System.Text.UTF8Encoding]::new($false))

$sourceCanal = Join-Path $script:MorrowRepoRoot 'docs\upstream\doc\中间件docker-compse一键安装\canal\conf'
$canalProperties = Get-Content -LiteralPath (Join-Path $sourceCanal 'canal.properties')
if (-not ($canalProperties -match '^canal\.mq\.servers\s*=')) { $canalProperties += 'canal.mq.servers=rocketmq-namesrv:9876' }
else { $canalProperties = $canalProperties -replace '^canal\.mq\.servers\s*=.*$', 'canal.mq.servers=rocketmq-namesrv:9876' }
$canalProperties = $canalProperties -replace '^rocketmq\.producer\.group\s*=.*$', 'rocketmq.producer.group=canal-topic'
$canalPropertiesPath = Join-Path $script:MorrowRuntimeRoot 'canal\conf\canal.properties'
$canalPropertiesText = [string]::Join("`n", $canalProperties) + "`n"

$instanceProperties = Get-Content -LiteralPath (Join-Path $sourceCanal 'example\instance.properties')
$instanceProperties = $instanceProperties -replace '^canal\.instance\.master\.address\s*=.*$', 'canal.instance.master.address=mysql:3306'
$instanceProperties = $instanceProperties -replace '^canal\.instance\.master\.journal\.name\s*=.*$', 'canal.instance.master.journal.name='
$instanceProperties = $instanceProperties -replace '^canal\.instance\.master\.position\s*=.*$', 'canal.instance.master.position=0'
$instanceProperties = $instanceProperties -replace '^canal\.instance\.dbUsername\s*=.*$', "canal.instance.dbUsername=$env:CANAL_USER"
$instanceProperties = $instanceProperties -replace '^canal\.instance\.dbPassword\s*=.*$', "canal.instance.dbPassword=$env:CANAL_PASSWORD"
$instancePropertiesPath = Join-Path $canalExample 'instance.properties'
$instancePropertiesText = [string]::Join("`n", $instanceProperties) + "`n"

foreach ($file in @(
    @{ Path = $canalPropertiesPath; Text = $canalPropertiesText },
    @{ Path = $instancePropertiesPath; Text = $instancePropertiesText }
)) {
    $existingText = if (Test-Path -LiteralPath $file.Path) { [System.IO.File]::ReadAllText($file.Path) } else { $null }
    if ($null -ne $existingText) { $existingText = $existingText.Replace("`r`n", "`n").Replace("`r", "`n") }
    if ($existingText -cne $file.Text) {
        [System.IO.File]::WriteAllText($file.Path, $file.Text, [System.Text.UTF8Encoding]::new($false))
    }
}

Write-Output 'Prepared idempotent SQL init, local MySQL grants, and Canal runtime configuration.'
