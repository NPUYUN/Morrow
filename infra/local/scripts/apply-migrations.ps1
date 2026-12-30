. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
. (Join-Path $PSScriptRoot 'recovery-schema.ps1')

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$registryPath = Join-Path $repoRoot 'infra\local\migration-registry.json'
$registry = Get-Content -LiteralPath $registryPath -Raw | ConvertFrom-Json
if ($registry.formatVersion -ne 1) { throw 'Unsupported migration registry format.' }
$orders = @($registry.migrations | ForEach-Object { [int]$_.order })
if (@($orders | Select-Object -Unique).Count -ne $orders.Count -or
        @($registry.migrations | Where-Object { $_.phase -notin @('core','guarded-order','guarded-payment','guarded-recovery','features') }).Count -gt 0) {
    throw 'Migration registry has duplicate order numbers or an unsupported phase.'
}
$phaseRanks = @{ core = 1; 'guarded-order' = 2; 'guarded-payment' = 3; 'guarded-recovery' = 4; features = 5 }
$lastRank = 0
foreach ($entry in @($registry.migrations | Sort-Object order)) {
    $rank = $phaseRanks[[string]$entry.phase]
    if ($rank -lt $lastRank) { throw 'Migration registry phase order conflicts with guarded prerequisites.' }
    $lastRank = $rank
}
foreach ($phase in @('guarded-order','guarded-payment','guarded-recovery')) {
    if (@($registry.migrations | Where-Object { $_.phase -eq $phase }).Count -ne 1) { throw "Expected exactly one migration in phase $phase." }
}
$registeredNames = @($registry.migrations | Sort-Object order | ForEach-Object { [string]$_.id })
$sqlNames = @($registeredNames + [string]$registry.historyMigration)
if (@($sqlNames | Select-Object -Unique).Count -ne $sqlNames.Count -or
        @($sqlNames | Where-Object { $_ -notmatch '^[A-Za-z0-9_.-]+\.sql$' }).Count -gt 0) {
    throw 'Migration registry contains duplicate or unsafe filenames.'
}
$actualNames = @(Get-ChildItem -LiteralPath (Join-Path $repoRoot 'database\migrations') -Filter '*.sql' -File | ForEach-Object { $_.Name })
$unregistered = @($actualNames | Where-Object { $_ -notin $sqlNames })
if ($unregistered.Count -gt 0) { throw "Unregistered migration files block apply: $($unregistered -join ', ')" }

function Get-MorrowMigrationChecksum {
    param([Parameter(Mandatory)][string] $Name)
    if ($Name -notin $sqlNames) { throw 'Unknown migration filename.' }
    $source = Join-Path $repoRoot "database\migrations\$Name"
    if (-not (Test-Path -LiteralPath $source -PathType Leaf) -or
            ((Get-Item -LiteralPath $source).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "Registered migration must be a regular source file: $Name"
    }
    return (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash.ToLowerInvariant()
}

function Assert-MorrowMigrationHistory {
    param([AllowEmptyCollection()][string[]] $Tokens)
    $values = @($Tokens | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    if ($values.Count % 2 -ne 0) { throw 'Migration history returned malformed rows.' }
    $seen = @{}
    for ($i = 0; $i -lt $values.Count; $i += 2) {
        $name = $values[$i]
        if ($name -notin $sqlNames -or $seen.ContainsKey($name)) { throw 'Migration history contains unknown or duplicate IDs.' }
        if ($values[$i + 1] -cne (Get-MorrowMigrationChecksum -Name $name)) {
            throw "Applied migration checksum changed for $name; the file is immutable."
        }
        $seen[$name] = $true
    }
    $gap = $false
    foreach ($name in $registeredNames) {
        if (-not $seen.ContainsKey($name)) { $gap = $true }
        elseif ($gap) { throw 'Migration history has a missing earlier migration; no SQL was replayed.' }
    }
    if ($seen.Count -gt 0 -and -not $seen.ContainsKey([string]$registry.historyMigration)) {
        throw 'Migration history is missing its own ledger version; investigate before adoption.'
    }
    return $seen
}

function Read-MorrowLegacyMigrationBaseline {
    param([Parameter(Mandatory)][string] $Path)
    if (-not [IO.Path]::IsPathFullyQualified($Path) -or -not (Test-Path -LiteralPath $Path -PathType Leaf) -or
            ((Get-Item -LiteralPath $Path).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Legacy migration adoption requires an explicit regular baseline JSON file.'
    }
    $baseline = Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json
    if ($baseline.formatVersion -ne 1 -or $baseline.reviewedAppliedMigrations -ne $true -or
            [string]::IsNullOrWhiteSpace([string]$baseline.reviewEvidence)) {
        throw 'Legacy baseline must reference reviewed evidence for already applied migrations.'
    }
    $entries = @($baseline.migrations)
    if ($entries.Count -eq 0 -or $entries.Count -gt $registeredNames.Count) { throw 'Legacy baseline must contain an applied migration prefix.' }
    for ($i = 0; $i -lt $entries.Count; $i++) {
        if ([string]$entries[$i].id -cne $registeredNames[$i] -or
                [string]$entries[$i].checksumSha256 -cne (Get-MorrowMigrationChecksum -Name $registeredNames[$i])) {
            throw 'Legacy baseline must match the ordered source checksums; no SQL was replayed.'
        }
        if ([int]$registry.migrations[$i].order -gt [int]$registry.legacyAdoptionMaxOrder) {
            throw 'Legacy baseline exceeds the reviewed legacy cutoff; new migrations must execute normally.'
        }
    }
    return $entries
}

function Invoke-MorrowMigrationSql {
    param([Parameter(Mandatory)][string] $Name)
    $checksum = Get-MorrowMigrationChecksum -Name $Name
    $staged = Join-Path $script:MorrowRuntimeRoot "mysql-seed\migrations\$Name"
    if (-not (Test-Path -LiteralPath $staged -PathType Leaf) -or
            ((Get-Item -LiteralPath $staged).Attributes -band [IO.FileAttributes]::ReparsePoint) -or
            (Get-FileHash -LiteralPath $staged -Algorithm SHA256).Hash.ToLowerInvariant() -cne $checksum) {
        throw "Staged migration differs from its source; prepare again before apply: $Name"
    }
    # Keep the entire file in one connection: migrations can contain several USE statements.
    $containerPath = "/morrow-seed/migrations/$Name"
    Invoke-MorrowCompose -ComposeArgs @('exec','-T','mysql','sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 -uroot < "$1"','sh',$containerPath) | Out-Null
    if ((Get-MorrowMigrationChecksum -Name $Name) -cne $checksum) { throw 'Migration source changed during execution; preserve the database and investigate.' }
}

function Get-MorrowMigrationRecord {
    param([Parameter(Mandatory)][string] $Name)
    $checksum = Get-MorrowMigrationChecksum -Name $Name
    $rows = @(Get-MorrowMysqlQueryResult -Sql "SELECT checksum_sha256 FROM mall4cloud_platform.morrow_schema_history WHERE migration_id='$Name';")
    if ($rows.Count -gt 1) { throw "Migration history has duplicate records for $Name." }
    if ($rows.Count -eq 1 -and -not [string]::IsNullOrWhiteSpace([string]$rows[0])) {
        if ([string]$rows[0] -ne $checksum) { throw "Applied migration checksum changed for $Name; the file is immutable." }
        return $true
    }
    return $false
}

function Set-MorrowMigrationRecord {
    param([Parameter(Mandatory)][string] $Name)
    $checksum = Get-MorrowMigrationChecksum -Name $Name
    if (Get-MorrowMigrationRecord -Name $Name) { return }
    # A packaged release has no .git and can contain uncommitted changes.
    # Only a clean checkout proves that HEAD contains the applied SQL bytes.
    $commit = 'uncommitted'
    if ((Test-Path -LiteralPath (Join-Path $repoRoot '.git')) -and (Get-Command git -ErrorAction SilentlyContinue)) {
        $sourcePaths = @('infra/local/migration-registry.json', "database/migrations/$Name")
        $sourceChanges = @(& git -C $repoRoot status --porcelain --untracked-files=all -- $sourcePaths 2>$null)
        if ($LASTEXITCODE -eq 0 -and $sourceChanges.Count -eq 0) {
            $head = (& git -C $repoRoot rev-parse --verify HEAD 2>$null | Select-Object -First 1)
            if ($LASTEXITCODE -eq 0 -and [string]$head -cmatch '^[0-9a-f]{40}$') { $commit = $head }
        }
    }
    $escapedCommit = ([string]$commit).Replace("'", "''")
    $sql = "INSERT INTO mall4cloud_platform.morrow_schema_history (migration_id,checksum_sha256,applied_at_utc,source_commit) VALUES ('$Name','$checksum',UTC_TIMESTAMP(6),'$escapedCommit');"
    Invoke-MorrowCompose -ComposeArgs @('exec','-T','mysql','sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 -uroot -e "$1"','sh',$sql) | Out-Null
}

function Invoke-MorrowRegisteredMigration {
    param([Parameter(Mandatory)][string] $Name)
    if (Get-MorrowMigrationRecord -Name $Name) {
        Write-Output "Migration already recorded and checksum verified: $Name."
        return
    }
    Invoke-MorrowMigrationSql -Name $Name
    Set-MorrowMigrationRecord -Name $Name
    Write-Output "Applied and recorded migration $Name."
}

function Get-MorrowMigrationId {
    param([Parameter(Mandatory)][string] $Phase)
    $match = @($registry.migrations | Where-Object { $_.phase -eq $Phase })
    if ($match.Count -ne 1) { throw "Expected exactly one migration in phase $Phase, got $($match.Count)." }
    return [string]$match[0].id
}

# Verify the complete existing ledger before executing any migration SQL.
# Existing installations without a ledger require an evidence-reviewed baseline;
# blindly replaying historical grants or data backfills is not safe adoption.
$historyName = [string]$registry.historyMigration
$historyExists = Get-MorrowMysqlQueryResult "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='mall4cloud_platform' AND table_name='morrow_schema_history';"
$historyTokens = if ([int]$historyExists[0] -eq 1) { @(Get-MorrowMysqlQueryResult 'SELECT migration_id,checksum_sha256 FROM mall4cloud_platform.morrow_schema_history ORDER BY migration_id;') } else { @() }
$history = Assert-MorrowMigrationHistory -Tokens $historyTokens
$baseline = @()
if (-not [string]::IsNullOrWhiteSpace($env:MORROW_LEGACY_MIGRATION_BASELINE_FILE)) {
    $baseline = @(Read-MorrowLegacyMigrationBaseline -Path $env:MORROW_LEGACY_MIGRATION_BASELINE_FILE)
}
if ($history.Count -eq 0 -or ($history.Count -eq 1 -and $history.ContainsKey($historyName))) {
    $legacyShape = Get-MorrowMysqlQueryResult @"
SELECT
  (SELECT COUNT(*) FROM information_schema.tables WHERE table_schema IN ('mall4cloud_order','mall4cloud_product','mall4cloud_biz') AND table_name IN ('checkout_submission','morrow_file_asset','consumer_review','order_aftersale','inventory_ledger')),
  (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema='mall4cloud_auth' AND table_name='auth_account' AND index_name='uk_sys_type_username');
"@
    # uk_sys_type_username is already part of database/mall4cloud-all.sql.
    # It cannot distinguish an untouched fresh base from a migrated installation.
    # The auth migration separately verifies its exact shape and is idempotent.
    if ([int]$legacyShape[0] -gt 0 -and $baseline.Count -eq 0) {
        throw 'Legacy migrated database has no trustworthy ledger. Supply MORROW_LEGACY_MIGRATION_BASELINE_FILE after reviewing applied-version evidence; no historical SQL was replayed.'
    }
}
if (-not $history.ContainsKey($historyName)) {
    Invoke-MorrowMigrationSql -Name $historyName
    Set-MorrowMigrationRecord -Name $historyName
}
foreach ($entry in $baseline) { Set-MorrowMigrationRecord -Name ([string]$entry.id) }

foreach ($entry in @($registry.migrations | Where-Object { $_.phase -eq 'core' } | Sort-Object order)) {
    Invoke-MorrowRegisteredMigration -Name ([string]$entry.id)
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
$orderMigrationName = Get-MorrowMigrationId -Phase 'guarded-order'
$orderMigrationRecorded = Get-MorrowMigrationRecord -Name $orderMigrationName
if ($orderIndexColumns -eq 0 -and $orderAllocationColumn -eq 0) {
    if ($orderMigrationRecorded) { throw 'BE-06-07 order history exists but its schema shape is absent; preserve the database and investigate.' }
    $duplicates = Get-MorrowMysqlQueryResult "SELECT COUNT(*) FROM (SELECT user_id,quote_id FROM mall4cloud_order.checkout_submission GROUP BY user_id,quote_id HAVING COUNT(*)>1) AS duplicate_claims;"
    $duplicateCount = [int]::Parse(([string]$duplicates[0]).Trim())
    if ($duplicateCount -gt 0) {
        throw 'BE-06-07 order migration stopped before DDL: duplicate quote claims exist in checkout_submission. Review query results manually; no rows were deleted.'
    }
    Invoke-MorrowMigrationSql -Name $orderMigrationName
    Set-MorrowMigrationRecord -Name $orderMigrationName
    Write-Output 'Applied BE-06-07 order idempotency and payment allocation migration.'
} elseif ($orderIndexColumns -eq 2 -and $orderIndexMatch -eq 2 -and $orderAllocationColumn -eq 1) {
    if (-not $orderMigrationRecorded) { Set-MorrowMigrationRecord -Name $orderMigrationName }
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
$paymentMigrationName = Get-MorrowMigrationId -Phase 'guarded-payment'
$paymentMigrationRecorded = Get-MorrowMigrationRecord -Name $paymentMigrationName
if ($paymentIndexColumns -eq 0 -and $paymentOpenGroupColumn -eq 0) {
    if ($paymentMigrationRecorded) { throw 'BE-06-07 payment history exists but its schema shape is absent; preserve the database and investigate.' }
    $duplicates = Get-MorrowMysqlQueryResult "SELECT COUNT(*) FROM (SELECT payment_group_id FROM mall4cloud_payment.checkout_payment_attempt WHERE status IN ('PENDING','PROCESSING','UNKNOWN') GROUP BY payment_group_id HAVING COUNT(*)>1) AS open_attempt_conflicts;"
    $duplicateCount = [int]::Parse(([string]$duplicates[0]).Trim())
    if ($duplicateCount -gt 0) {
        throw 'BE-06-07 payment migration stopped before DDL: groups with multiple unresolved attempts exist. Verify provider state; no attempts were changed.'
    }
    Invoke-MorrowMigrationSql -Name $paymentMigrationName
    Set-MorrowMigrationRecord -Name $paymentMigrationName
    Write-Output 'Applied BE-06-07 payment open-attempt migration.'
} elseif ($paymentIndexColumns -eq 1 -and $paymentIndexMatch -eq 1 -and $paymentOpenGroupColumn -eq 1) {
    if (-not $paymentMigrationRecorded) { Set-MorrowMigrationRecord -Name $paymentMigrationName }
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
$recoveryMigrationName = Get-MorrowMigrationId -Phase 'guarded-recovery'
$recoveryMigrationRecorded = Get-MorrowMigrationRecord -Name $recoveryMigrationName
if ($recoveryComplete) {
    if (-not $recoveryMigrationRecorded) { Set-MorrowMigrationRecord -Name $recoveryMigrationName }
    Write-Output 'BE-06-08 transaction recovery migration is already present; no DDL was repeated.'
} elseif ($recoveryFresh) {
    if ($recoveryMigrationRecorded) { throw 'BE-06-08 history exists but its schema shape is absent; preserve the database and investigate.' }
    $openConflicts = Get-MorrowMysqlQueryResult "SELECT COUNT(*) FROM (SELECT payment_group_id FROM mall4cloud_payment.checkout_payment_attempt WHERE status IN ('CREATING','PENDING','PROCESSING','UNKNOWN') GROUP BY payment_group_id HAVING COUNT(*)>1) AS unresolved_attempt_conflicts;"
    if ([int]$openConflicts[0] -gt 0) {
        throw 'BE-06-08 stopped before DDL: duplicate unresolved payment attempts exist. Verify provider state; no attempts were changed.'
    }
    Invoke-MorrowMigrationSql -Name $recoveryMigrationName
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
    Set-MorrowMigrationRecord -Name $recoveryMigrationName
    Write-Output 'Applied and verified BE-06-08 transaction recovery migration.'
} else {
    throw 'BE-06-08 transaction recovery migration is partially present or has a conflicting definition. No BE-06-08 DDL was run; inspect order.version, checkout_payment_group.trade_id and checkout_payment_attempt before recovery.'
}

# Merchant v0.7 upgrades depend on the complete order recovery shape above.
# These migrations guard their additive DDL and preserve existing stock/orders.
foreach ($entry in @($registry.migrations | Where-Object { $_.phase -eq 'features' } | Sort-Object order)) {
    Invoke-MorrowRegisteredMigration -Name ([string]$entry.id)
}
