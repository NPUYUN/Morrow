Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '../scripts/merchant-read-checks.ps1')

function Assert-ReadRejected {
    param([scriptblock] $Read, [string] $Reason)
    try { & $Read | Out-Null }
    catch {
        if ($_.Exception.Message -notlike "*$Reason*") { throw }
        return
    }
    throw "Expected rejection for $Reason"
}

$page = '{"list":[{"shopId":77},{"shopId":"77"},{"shopId":77}]}' | ConvertFrom-Json
Assert-MorrowMerchantPage 'staff' $page '77'
foreach ($badRow in @('{}', '{"shopId":null}', '{"shopId":[77]}', '{"shopId":88}')) {
    $page.list[2] = $badRow | ConvertFrom-Json
    Assert-ReadRejected { Assert-MorrowMerchantPage 'staff' $page '77' } 'scope mismatch'
}
Assert-ReadRejected { Assert-MorrowMerchantPage 'products' $page '0' } 'invalid tenant'
$zero = [pscustomobject]@{refundId = 'zero-3b5e673a-c671-4105-81d7-f31a0c41382b'}
$unassigned = [pscustomobject]@{refundId = $null}
$cash = [pscustomobject]@{refundId = '9223372036854775807'}
if ($null -ne (Get-MorrowCashRefundId @($zero, $unassigned))) { throw 'Unexpected payment lookup.' }
if ((Get-MorrowCashRefundId @($zero, $cash)) -cne $cash.refundId) { throw 'Missing cash refund.' }
foreach ($bad in @('9223372036854775808', 'zero-', 'zero-../other', '0', ('1' * 41))) {
    Assert-ReadRejected { Get-MorrowCashRefundId @($cash, [pscustomobject]@{refundId = $bad}) } 'Unexpected aftersale'
}
Write-Output 'Merchant scope and cash refund selection passed. No network calls.'
