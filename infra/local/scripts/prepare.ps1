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
$migrationRegistryPath = Join-Path $script:MorrowRepoRoot 'infra\local\migration-registry.json'
$migrationRegistry = Get-Content -LiteralPath $migrationRegistryPath -Raw | ConvertFrom-Json
if ($migrationRegistry.formatVersion -ne 1 -or [string]::IsNullOrWhiteSpace([string]$migrationRegistry.historyMigration)) {
    throw 'Migration registry is missing or has an unsupported format.'
}
$registeredMigrations = @($migrationRegistry.migrations | Sort-Object order | ForEach-Object { [string]$_.id })
$registeredMigrations += [string]$migrationRegistry.historyMigration
if (@($registeredMigrations | Select-Object -Unique).Count -ne $registeredMigrations.Count) {
    throw 'Migration registry contains duplicate SQL file IDs.'
}
foreach ($name in $registeredMigrations) {
    if ($name -notmatch '^[A-Za-z0-9_.-]+\.sql$') { throw 'Migration registry contains an unsafe filename.' }
    $source = Join-Path $script:MorrowRepoRoot "database\migrations\$name"
    if (-not (Test-Path -LiteralPath $source -PathType Leaf)) { throw "Registered migration is missing: $name" }
    Copy-Item -LiteralPath $source -Destination (Join-Path $mysqlMigrations $name) -Force
}
$actualMigrations = @(Get-ChildItem -LiteralPath (Join-Path $script:MorrowRepoRoot 'database\migrations') -Filter '*.sql' -File | ForEach-Object { $_.Name } | Sort-Object)
$unregisteredMigrations = @($actualMigrations | Where-Object { $_ -notin $registeredMigrations })
if ($unregisteredMigrations.Count -gt 0) {
    throw "Unregistered migration files block local initialization: $($unregisteredMigrations -join ', ')"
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
if ($IsLinux) {
    # mysqld reads the base SQL as the image's mysql user, including on a
    # host with umask 077. Grants are consumed by a separate root-only exec.
    & chmod 0755 -- $mysqlInit
    if ($LASTEXITCODE -ne 0) { throw 'Cannot prepare the MySQL initialization directory.' }
    & chmod 0644 -- (Join-Path $mysqlInit '10-mall4cloud.sql') (Join-Path $mysqlInit '20-nacos.sql') (Join-Path $mysqlInit '21-seata.sql')
    if ($LASTEXITCODE -ne 0) { throw 'Cannot prepare the MySQL initialization SQL files.' }
    & chmod 0600 -- $grantFile
    if ($LASTEXITCODE -ne 0) { throw 'Cannot protect the MySQL grant file.' }
}

$sourceCanal = Join-Path $script:MorrowRepoRoot 'docs\upstream\doc\中间件docker-compse一键安装\canal\conf'
$canalProperties = Get-Content -LiteralPath (Join-Path $sourceCanal 'canal.properties')
foreach ($key in @('canal.mq.servers', 'rocketmq.namesrv.addr')) {
    $pattern = '^' + [regex]::Escape($key) + '\s*=.*$'
    $setting = "$key=rocketmq-namesrv:9876"
    if ($canalProperties -match $pattern) { $canalProperties = $canalProperties -replace $pattern, $setting }
    else { $canalProperties += $setting }
}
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
if ($IsLinux) {
    & chmod 0644 -- $canalPropertiesPath
    if ($LASTEXITCODE -ne 0) { throw 'Cannot make the Canal server configuration readable.' }
}

Write-Output 'Prepared idempotent SQL init, local MySQL grants, and Canal runtime configuration.'
