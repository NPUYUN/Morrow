param([switch] $Resume)
. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
if ($env:MORROW_PAYMENT_ADAPTER -ne 'disabled' -or $env:MORROW_TEST_PHONE -notmatch '^199') {
    throw 'Requires disabled baseline payments and a synthetic local consumer.'
}
if (([string]$env:MORROW_INSIDE_EVENTS_SECRET).Length -lt 32) {
    throw 'Configure MORROW_INSIDE_EVENTS_SECRET (at least 32 random characters) in the ignored local .env before this audit.'
}
$statePath = Join-Path $script:MorrowRuntimeRoot 'aftersale-integration-state.json'
if ((Test-Path -LiteralPath $statePath) -and -not $Resume) { throw 'Retained audit exists; inspect and use -Resume.' }
$testExit = 1
$restoreSucceeded = $false
try {
    $carrier = Get-MorrowMysqlQueryResult -Sql "SELECT COUNT(*),COALESCE(MAX(enabled),0),SUM(mode='TEST' AND tracking_pattern='^MORROWTEST[0-9]{12}$') FROM mall4cloud_order.logistics_carrier WHERE carrier_code='MORROW_LOCAL_TEST';"
    if ([int]$carrier[0] -gt 0 -and [int]$carrier[2] -ne 1) { throw 'Test carrier code belongs to another configuration.' }
    & (Join-Path $PSScriptRoot 'start-backend.ps1') -SkipBuild -PaymentTestOutcome SUCCEEDED
    $pythonArgs = @((Join-Path $PSScriptRoot 'verify-aftersale-integration.py'), '--run-fixtures', '--browser-ui')
    if ($Resume) { $pythonArgs += '--resume' }
    & python @pythonArgs
    $testExit = $LASTEXITCODE
} finally {
    & (Join-Path $PSScriptRoot 'start-backend.ps1') -SkipBuild
    if (Test-Path -LiteralPath $statePath) {
        & python (Join-Path $PSScriptRoot 'verify-aftersale-integration.py') --verify-restored
        $restoreSucceeded = $LASTEXITCODE -eq 0
    }
}
if ($testExit -ne 0 -or -not $restoreSucceeded) { throw 'Management TEST integration failed; inspect retained journal before resuming.' }
Write-Output 'Management TEST integration passed; baseline payment runtime restored.'
