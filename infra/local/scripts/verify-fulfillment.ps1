param([switch] $Resume, [switch] $PaidAftersaleOnly,
    [ValidatePattern('^[a-z][a-z0-9-]{0,47}$')][string] $RunName = 'fulfillment')
. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
if ($PaidAftersaleOnly -and -not $Resume) { throw 'PaidAftersaleOnly requires the retained paid order and -Resume.' }
if ($env:MORROW_PAYMENT_ADAPTER -ne 'disabled' -or $env:MORROW_TEST_PHONE -notmatch '^199') {
    throw 'This test requires the disabled baseline payment adapter and a synthetic 199 consumer.'
}
$carrierRestore = $null
$testExit = 1
$restoreSucceeded = $false
try {
    $shape = Get-MorrowMysqlQueryResult -Sql "SELECT COUNT(*),COALESCE(MAX(enabled),0),SUM(mode='TEST' AND tracking_pattern='^MORROWTEST[0-9]{12}$') FROM mall4cloud_order.logistics_carrier WHERE carrier_code='MORROW_LOCAL_TEST';"
    if ([int]$shape[0] -gt 0 -and [int]$shape[2] -ne 1) { throw 'The test carrier code is already used by another configuration.' }
    $carrierRestore = [int]$shape[1]
    Get-MorrowMysqlQueryResult -Sql "INSERT INTO mall4cloud_order.logistics_carrier(carrier_code,name,tracking_pattern,enabled,mode) VALUES('MORROW_LOCAL_TEST','Morrow local test carrier','^MORROWTEST[0-9]{12}$',1,'TEST') ON DUPLICATE KEY UPDATE enabled=1;" | Out-Null
    if ($Resume) {
        # Resume the retained paid order without reopening payment channels.
        & (Join-Path $PSScriptRoot 'start-backend.ps1') -SkipBuild
    } else {
        & (Join-Path $PSScriptRoot 'start-backend.ps1') -SkipBuild -PaymentTestOutcome SUCCEEDED
    }
    $pythonArgs = @((Join-Path $PSScriptRoot 'verify-fulfillment.py'), '--run-name', $RunName)
    if ($Resume) { $pythonArgs += '--resume' }
    if ($PaidAftersaleOnly) { $pythonArgs += '--paid-aftersale-only' }
    & python @pythonArgs
    $testExit = $LASTEXITCODE
} finally {
    try {
        if ($null -ne $carrierRestore) {
            Get-MorrowMysqlQueryResult -Sql "UPDATE mall4cloud_order.logistics_carrier SET enabled=$carrierRestore WHERE carrier_code='MORROW_LOCAL_TEST' AND mode='TEST' AND tracking_pattern='^MORROWTEST[0-9]{12}$';" | Out-Null
        }
    } finally {
        # Restore payment even if the test-carrier configuration could not be restored.
        & (Join-Path $PSScriptRoot 'start-backend.ps1') -SkipBuild
        & python (Join-Path $PSScriptRoot 'verify-fulfillment.py') --run-name $RunName --verify-restored
        $restoreSucceeded = $LASTEXITCODE -eq 0
    }
}
if ($testExit -ne 0 -or -not $restoreSucceeded) { throw 'Synthetic fulfillment did not fully pass; inspect the ignored fulfillment report and retained run state before resuming.' }
if ($PaidAftersaleOnly) {
    Write-Output 'Paid-order aftersale checks passed; fulfillment remains blocked. Baseline payment was restored.'
} else {
    Write-Output 'Synthetic fulfillment passed and the baseline disabled payment profile was restored.'
}
