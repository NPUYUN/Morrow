param([switch] $Resume)
. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
if ($env:MORROW_AUTH_SMS_TEST_SINK_ENABLED -ne 'false' -or $env:MORROW_PAYMENT_ADAPTER -ne 'disabled' -or $env:MORROW_AUTH_FLOW_PHONE -ne '19900000017') {
    throw 'Auth verification requires disabled saved SMS/payment settings and the dedicated synthetic phone.'
}
$testExit = 1
$restoreExit = 1
try {
    & (Join-Path $PSScriptRoot 'start-backend.ps1') -SkipBuild -AuthTestSink
    $pythonArgs = @((Join-Path $PSScriptRoot 'verify-consumer-auth.py'))
    if ($Resume) { $pythonArgs += '--resume' }
    & python @pythonArgs
    $testExit = $LASTEXITCODE
} finally {
    try {
        & python (Join-Path $PSScriptRoot 'verify-consumer-auth.py') --restore-config
        if ($LASTEXITCODE -ne 0) { throw 'Synthetic public configuration did not restore exactly.' }
    } finally {
        & (Join-Path $PSScriptRoot 'start-backend.ps1') -SkipBuild
        & python (Join-Path $PSScriptRoot 'verify-consumer-auth.py') --verify-restored
        $restoreExit = $LASTEXITCODE
    }
}
if ($testExit -ne 0 -or $restoreExit -ne 0) {
    throw 'Auth flow did not fully pass. Inspect the ignored state/report before resuming; do not duplicate registration.'
}
Write-Output 'Synthetic auth verified; public configuration and disabled SMS baseline restored.'
