$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$sourceRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$fixtureRoot = Join-Path ([IO.Path]::GetTempPath()) ('morrow-migration-offline-' + [guid]::NewGuid().ToString('N'))
$savedBaseline = [Environment]::GetEnvironmentVariable('MORROW_LEGACY_MIGRATION_BASELINE_FILE')
$checks = 0

function Assert-Fixture([bool] $Condition, [string] $Message) {
    if (-not $Condition) { throw $Message }
    $script:checks++
}

try {
    $scripts = Join-Path $fixtureRoot 'infra\local\scripts'
    $migrations = Join-Path $fixtureRoot 'database\migrations'
    $staged = Join-Path $fixtureRoot 'infra\local\.runtime\mysql-seed\migrations'
    New-Item -ItemType Directory -Path $scripts, $migrations, $staged -Force | Out-Null
    Copy-Item -LiteralPath (Join-Path $sourceRoot 'infra\local\scripts\apply-migrations.ps1') -Destination $scripts
    Copy-Item -LiteralPath (Join-Path $sourceRoot 'infra\local\scripts\recovery-schema.ps1') -Destination $scripts
    Copy-Item -LiteralPath (Join-Path $sourceRoot 'infra\local\migration-registry.json') -Destination (Join-Path $fixtureRoot 'infra\local\migration-registry.json')
    foreach ($sql in Get-ChildItem -LiteralPath (Join-Path $sourceRoot 'database\migrations') -Filter '*.sql' -File) {
        Copy-Item -LiteralPath $sql.FullName -Destination $migrations
        Copy-Item -LiteralPath $sql.FullName -Destination $staged
    }
    $mockCommon = @'
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$script:MorrowRuntimeRoot = Join-Path (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path 'infra\local\.runtime'
function Import-MorrowEnv {}
function docker { throw 'External Docker invocation is forbidden in migration fixtures.' }
function git {
    $global:LASTEXITCODE = 0
    return ' M offline-fixture'
}
function Get-MorrowMysqlQueryResult {
    param([string] $Sql)
    if ($Sql -match "SELECT COUNT\(\*\).*table_name='morrow_schema_history'") { return ,@([string][int]$script:mockHistoryExists) }
    if ($Sql -match '^SELECT migration_id,checksum_sha256') {
        $values = @()
        foreach ($name in @($script:mockHistory.Keys | Sort-Object)) { $values += $name; $values += $script:mockHistory[$name] }
        return ,$values
    }
    if ($Sql -match "SELECT checksum_sha256.*migration_id='([^']+)'") {
        $name = $Matches[1]
        return ,@($(if ($script:mockHistory.ContainsKey($name)) { $script:mockHistory[$name] } else { '' }))
    }
    if ($Sql.Contains("table_name IN ('checkout_submission'")) { return ,@([string][int]$script:mockLegacyShape, '0') }
    if ($Sql.Contains("index_name='uk_checkout_submission_quote'")) { return ,@('2','2','1') }
    if (-not $Sql.Contains("table_name='order'") -and $Sql.Contains("index_name='uk_checkout_attempt_one_open_group'")) { return ,@('1','1','1') }
    if ($Sql.Contains("table_name='order'")) { return ,@('1','1','1','1','1','1','1','1','1','1','7','0','0','0','1','0','1','3') }
    throw 'Unexpected SQL query in offline migration fixture.'
}
function Invoke-MorrowCompose {
    param([string[]] $ComposeArgs)
    $last = [string]$ComposeArgs[-1]
    if ($last.StartsWith('/morrow-seed/migrations/')) {
        if (-not ($ComposeArgs -join ' ').Contains('mysql --default-character-set=utf8mb4')) {
            throw 'Migration input must be decoded as UTF-8 by the actual MySQL client.'
        }
        $name = $last.Substring('/morrow-seed/migrations/'.Length)
        $script:mockSqlFiles.Add($name)
        if ($name -eq $script:fixtureRegistry.historyMigration) { $script:mockHistoryExists = $true }
        return
    }
    if ($last -match "^INSERT INTO mall4cloud_platform\.morrow_schema_history.*VALUES \('([^']+)','([a-f0-9]{64})'") {
        if (-not ($ComposeArgs -join ' ').Contains('mysql --default-character-set=utf8mb4')) {
            throw 'Migration history SQL must use the same explicit UTF-8 client encoding.'
        }
        if ($last.Contains('ON DUPLICATE KEY UPDATE')) { throw 'Ledger checksum overwrite was attempted.' }
        if ($script:mockHistory.ContainsKey($Matches[1])) { throw 'Duplicate ledger INSERT in fixture.' }
        $script:mockHistory[$Matches[1]] = $Matches[2]
        return
    }
    throw 'Unexpected external command in offline migration fixture.'
}
'@
    [IO.File]::WriteAllText((Join-Path $scripts 'common.ps1'), $mockCommon, [Text.UTF8Encoding]::new($false))
    $script:fixtureRegistry = Get-Content -LiteralPath (Join-Path $fixtureRoot 'infra\local\migration-registry.json') -Raw | ConvertFrom-Json
    $ordered = @($script:fixtureRegistry.migrations | Sort-Object order | ForEach-Object { [string]$_.id })
    $historyName = [string]$script:fixtureRegistry.historyMigration
    $allHashes = @{}
    foreach ($name in @($ordered + $historyName)) { $allHashes[$name] = (Get-FileHash -LiteralPath (Join-Path $migrations $name) -Algorithm SHA256).Hash.ToLowerInvariant() }

    function Reset-Fixture([bool] $HistoryExists, [bool] $LegacyShape, [string[]] $Applied) {
        $script:mockHistoryExists = $HistoryExists
        $script:mockLegacyShape = $LegacyShape
        $script:mockHistory = @{}
        foreach ($name in $Applied) { $script:mockHistory[$name] = $allHashes[$name] }
        $script:mockSqlFiles = [Collections.Generic.List[string]]::new()
        Remove-Item Env:MORROW_LEGACY_MIGRATION_BASELINE_FILE -ErrorAction SilentlyContinue
    }
    function Invoke-Fixture {
        . (Join-Path $scripts 'apply-migrations.ps1') | Out-Null
    }
    function Assert-FixtureRejected([string] $Expected) {
        $caught = $false
        try { Invoke-Fixture } catch {
            if ($_.Exception.Message -notlike "*$Expected*") { throw }
            $caught = $true
        }
        Assert-Fixture $caught "Migration fixture did not reject: $Expected"
        Assert-Fixture ($script:mockSqlFiles.Count -eq 0) 'A migration SQL file ran before the unsafe state was rejected.'
    }

    Reset-Fixture $true $true @($ordered + $historyName)
    Invoke-Fixture
    Assert-Fixture ($script:mockSqlFiles.Count -eq 0) 'Recorded migrations were replayed.'

    Reset-Fixture $true $true @($ordered + $historyName)
    $script:mockHistory[$ordered[-1]] = '0' * 64
    Assert-FixtureRejected 'checksum changed'

    Reset-Fixture $true $true @($ordered + $historyName)
    $script:mockHistory['unknown.sql'] = '0' * 64
    Assert-FixtureRejected 'unknown or duplicate'

    Reset-Fixture $true $true @($ordered + $historyName)
    $script:mockHistory.Remove($ordered[0])
    Assert-FixtureRejected 'missing earlier migration'

    Reset-Fixture $true $true $ordered
    Assert-FixtureRejected 'missing its own ledger'

    Reset-Fixture $false $true @()
    Assert-FixtureRejected 'no trustworthy ledger'
    Assert-Fixture (-not $script:mockHistoryExists) 'Legacy rejection created a ledger before review.'

    $baselinePath = Join-Path $fixtureRoot 'reviewed-baseline.json'
    $legacyPrefix = @($script:fixtureRegistry.migrations | Where-Object { $_.order -le $script:fixtureRegistry.legacyAdoptionMaxOrder } | Sort-Object order | ForEach-Object { [string]$_.id })
    $newCount = $ordered.Count - $legacyPrefix.Count
    $baselineEntries = @($legacyPrefix | ForEach-Object { @{ id = $_; checksumSha256 = $allHashes[$_] } })
    $baseline = @{ formatVersion = 1; reviewedAppliedMigrations = $true; reviewEvidence = 'offline fixture only'; migrations = $baselineEntries }
    $baseline | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $baselinePath -Encoding utf8
    Reset-Fixture $false $true @()
    $env:MORROW_LEGACY_MIGRATION_BASELINE_FILE = $baselinePath
    Invoke-Fixture
    Assert-Fixture ($script:mockSqlFiles.Count -eq ($newCount + 1)) 'Adoption must run only ledger bootstrap and new migrations.'
    foreach ($name in $legacyPrefix) { Assert-Fixture ($name -notin $script:mockSqlFiles) "Historical migration was replayed during adoption: $name" }
    Assert-Fixture ($script:mockHistory.Count -eq $allHashes.Count) 'Adoption and pending versions were not recorded.'
    $script:mockSqlFiles.Clear()
    Invoke-Fixture
    Assert-Fixture ($script:mockSqlFiles.Count -eq 0) 'Second apply replayed migration SQL.'

    Reset-Fixture $true $true @($legacyPrefix + $historyName)
    $newName = $ordered[$legacyPrefix.Count]
    Add-Content -LiteralPath (Join-Path $staged $newName) -Value '-- changed staged fixture'
    Assert-FixtureRejected 'Staged migration differs'
    Assert-Fixture (-not $script:mockHistory.ContainsKey($newName)) 'Staged checksum mismatch was recorded as applied.'
    Copy-Item -LiteralPath (Join-Path $migrations $newName) -Destination (Join-Path $staged $newName) -Force

    Reset-Fixture $false $true @()
    $baseline.migrations[0].checksumSha256 = '0' * 64
    $baseline | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $baselinePath -Encoding utf8
    $env:MORROW_LEGACY_MIGRATION_BASELINE_FILE = $baselinePath
    Assert-FixtureRejected 'ordered source checksums'

    Reset-Fixture $false $true @()
    $tooLong = @($ordered | Select-Object -First ($legacyPrefix.Count + 1) | ForEach-Object { @{ id = $_; checksumSha256 = $allHashes[$_] } })
    $baseline.migrations = $tooLong
    $baseline | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath $baselinePath -Encoding utf8
    $env:MORROW_LEGACY_MIGRATION_BASELINE_FILE = $baselinePath
    Assert-FixtureRejected 'reviewed legacy cutoff'
    Write-Output "$checks migration runner offline checks passed. Docker, Git, databases and shared runtime were not accessed."
} finally {
    if ($null -eq $savedBaseline) { Remove-Item Env:MORROW_LEGACY_MIGRATION_BASELINE_FILE -ErrorAction SilentlyContinue }
    else { $env:MORROW_LEGACY_MIGRATION_BASELINE_FILE = $savedBaseline }
    $resolvedFixture = [IO.Path]::GetFullPath($fixtureRoot)
    $expectedParent = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\','/') + [IO.Path]::DirectorySeparatorChar
    if (-not $resolvedFixture.StartsWith($expectedParent, [StringComparison]::OrdinalIgnoreCase) -or
            [IO.Path]::GetFileName($resolvedFixture) -notlike 'morrow-migration-offline-*') {
        throw 'Fixture cleanup boundary mismatch; the temporary directory was retained.'
    }
    if (Test-Path -LiteralPath $resolvedFixture) { Remove-Item -LiteralPath $resolvedFixture -Recurse -Force }
}
