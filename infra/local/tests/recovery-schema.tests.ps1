$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '..\scripts\recovery-schema.ps1')
. (Join-Path $PSScriptRoot '..\scripts\common.ps1')
$composeImplementation = ${function:Invoke-MorrowCompose}

# Baselines reflect the repository's BE-06/07 DDL and the completed BE-06/08 upgrade.
$fresh = @(1, 0, 0, 0, 0, 1, 1, 0, 0, 1, 0, 0, 1, 1, 0, 1, 0, 2)
$complete = @(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 7, 0, 0, 0, 1, 0, 1, 3)
$checks = 0
function Assert-State([int[]] $Shape, [string] $Expected) {
    $actual = Get-MorrowRecoverySchemaState -Shape $Shape
    if ($actual -ne $Expected) { throw "Expected $Expected schema; got $actual." }
    $script:checks++
}
Assert-State $fresh 'fresh'
Assert-State $complete 'complete'

$partial = $fresh.Clone(); $partial[3] = 1
Assert-State $partial 'conflict'
$missingVersion = $fresh.Clone(); $missingVersion[0] = 0; $missingVersion[13] = 0
Assert-State $missingVersion 'conflict'
$regularColumn = $fresh.Clone(); $regularColumn[11] = 1; $regularColumn[15] = 0
Assert-State $regularColumn 'conflict'
$wrongIndex = $fresh.Clone(); $wrongIndex[6] = 0
Assert-State $wrongIndex 'conflict'
$partialTables = $fresh.Clone(); $partialTables[10] = 1
Assert-State $partialTables 'conflict'
$wrongVersion = $complete.Clone(); $wrongVersion[14] = 0; $wrongVersion[13] = 1
Assert-State $wrongVersion 'conflict'
$wrongExpression = $complete.Clone(); $wrongExpression[16] = 0; $wrongExpression[15] = 1
Assert-State $wrongExpression 'conflict'
$extraIndexColumn = $complete.Clone(); $extraIndexColumn[17] = 4
Assert-State $extraIndexColumn 'conflict'
try {
    Get-MorrowRecoverySchemaState -Shape @(1, 0) | Out-Null
    throw 'Incomplete metadata was accepted.'
} catch {
    if ($_.Exception.Message -eq 'Incomplete metadata was accepted.') { throw }
    $checks++
}
function Invoke-MorrowCompose { param([string[]] $ComposeArgs) return '0' }
$rows = Get-MorrowMysqlQueryResult -Sql 'SELECT 0;'
if ($rows.Count -ne 1 -or $rows[0] -isnot [string] -or [int]$rows[0] -ne 0) { throw 'Scalar SQL count was not preserved as a string token array.' }
$checks++
function Invoke-MorrowCompose { param([string[]] $ComposeArgs) return "0`t1" }
$rows = Get-MorrowMysqlQueryResult -Sql 'SELECT 0,1;'
if ($rows.Count -ne 2 -or [int]$rows[1] -ne 1) { throw 'Multiple SQL columns were not preserved.' }
$checks++
Set-Item Function:Invoke-MorrowCompose -Value $composeImplementation
function docker { $script:capturedDockerArgs = @($args); $global:LASTEXITCODE = 0 }
Invoke-MorrowCompose -ComposeArgs @('exec', '-T', 'redis', 'sh', '-c', "set -eu`r`necho ok", 'sh', 'literal\path with spaces')
if ($script:capturedDockerArgs -notcontains "set -eu`necho ok") { throw 'Container shell script retained Windows CRLF.' }
$checks++
if ($script:capturedDockerArgs -notcontains 'literal\path with spaces') { throw 'Container argument boundaries changed.' }
$checks++
$null = Get-MorrowMysqlQueryResult -Sql 'SELECT 1;'
if (($script:capturedDockerArgs -join ' ') -notmatch 'mysql --default-character-set=utf8mb4') {
    throw 'MySQL query helper did not specify the UTF-8 client encoding.'
}
$checks++
if ((Get-MorrowRecordedPid '12345') -ne 12345) { throw 'Legacy PID record was not recognized.' }
$checks++
if ((Get-MorrowRecordedPid ([pscustomobject]@{ pid = 12345; jarSha256 = 'test' })) -ne 12345) { throw 'Structured PID record was not recognized.' }
$checks++
if ((Get-MorrowRecordedPid @{ pid = 12345; jarSha256 = 'test' }) -ne 12345) { throw 'Dictionary PID record was not recognized.' }
$checks++
if ((Get-MorrowRecordedPid ([ordered]@{ pid = '12345' })) -ne 12345) { throw 'Ordered dictionary PID record was not recognized.' }
$checks++
if ((Get-MorrowRecordedPid ([pscustomobject]@{ other = 12345 })) -ne 0) { throw 'Unrecognized record was treated as a process ID.' }
$checks++
foreach ($invalid in @('0', '-1', 'bad', '999999999999999999999')) {
    if ((Get-MorrowRecordedPid $invalid) -ne 0) { throw 'Invalid process ID was accepted.' }
}
$checks++
if ((Get-MorrowRuntimeProfile 12345) -ne 'local') { throw 'Legacy process profile was not treated as the baseline.' }
$checks++
if ((Get-MorrowRuntimeProfile ([pscustomobject]@{ pid = 12345; runtimeProfile = 'payment-test-SUCCEEDED' })) -eq 'local') { throw 'A test payment process could be reused as the baseline.' }
$checks++
if ((Get-MorrowRuntimeProfile ([ordered]@{ pid = 12345; runtimeProfile = 'local' })) -ne 'local') { throw 'Baseline profile was not recognized.' }
$checks++
if ((Get-MorrowRuntimeProfile ([ordered]@{ runtimeProfile = 'payment-test-PENDING' })) -eq 'payment-test-SUCCEEDED') { throw 'Different test outcomes were treated as the same runtime.' }
$checks++
if ((Get-MorrowRuntimeProfile ([ordered]@{ pid = 12345; runtimeProfile = 'auth-test-sink' })) -eq 'local') { throw 'A temporary auth test sink was treated as the baseline.' }
$checks++
$legacyPaymentArgs = @(Get-MorrowPaymentTestArguments 'payment-test-SUCCEEDED')
if ($legacyPaymentArgs.Count -ne 3 -or $legacyPaymentArgs -notcontains '--morrow.payment.test-refund-outcome=UNKNOWN') {
    throw 'Legacy payment TEST profile lost its UNKNOWN refund default.'
}
$checks++
$failedRefundArgs = @(Get-MorrowPaymentTestArguments 'payment-test-SUCCEEDED-refund-FAILED')
if ($failedRefundArgs -notcontains '--morrow.payment.test-outcome=SUCCEEDED' -or $failedRefundArgs -notcontains '--morrow.payment.test-refund-outcome=FAILED') {
    throw 'Explicit refund outcome did not survive runtime profile decoding.'
}
$checks++
$successfulRefundArgs = @(Get-MorrowPaymentTestArguments 'payment-test-SUCCEEDED-refund-SUCCEEDED')
if ($successfulRefundArgs -notcontains '--morrow.payment.test-refund-outcome=SUCCEEDED' -or ($successfulRefundArgs -join ',') -eq ($failedRefundArgs -join ',')) {
    throw 'Distinct refund outcomes could reuse the wrong TEST process.'
}
$checks++
$retryRefundArgs = @(Get-MorrowPaymentTestArguments 'payment-test-SUCCEEDED-refund-FAILED-retry-SUCCEEDED')
if ($retryRefundArgs -notcontains '--morrow.payment.test-refund-outcome=FAILED' -or $retryRefundArgs -notcontains '--morrow.payment.test-refund-retry-outcome=SUCCEEDED') {
    throw 'Explicit initial failure and retry success did not remain distinct.'
}
$checks++
foreach ($invalidProfile in @('local', 'payment-test-LIVE', 'payment-test-SUCCEEDED-refund-LIVE', 'payment-test-SUCCEEDED-retry-LIVE')) {
    $rejected = $false
    try { Get-MorrowPaymentTestArguments $invalidProfile | Out-Null } catch { $rejected = $true }
    if (-not $rejected) { throw 'Unsupported TEST payment runtime profile was accepted.' }
}
$checks++
Write-Output "$checks recovery schema/query/shell/PID/profile checks passed. No database was modified."
