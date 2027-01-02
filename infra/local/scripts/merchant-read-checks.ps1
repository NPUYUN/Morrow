# Used by the local read-only smoke check. Do not log any row contents.
function Assert-MorrowMerchantPage {
    param([string] $Label, $Page, [string] $TenantId)
    if ($TenantId -cnotmatch '\A[1-9][0-9]{0,18}\z' -or ($TenantId -as [long]) -eq $null) {
        throw "$Label invalid tenant."
    }
    if ($Page.list -isnot [array]) { throw "$Label missing list." }
    foreach ($row in $Page.list) {
        if (-not $row.PSObject.Properties['shopId'] -or $row.shopId -is [array] -or [string]$row.shopId -cne $TenantId) {
            throw "$Label shop scope mismatch."
        }
    }
}

function Get-MorrowCashRefundId {
    param([array] $Rows)
    $firstCash = $null
    foreach ($row in $Rows) {
        if (-not $row.PSObject.Properties['refundId'] -or $null -eq $row.refundId) { continue }
        if ($row.refundId -is [array]) { throw 'Unexpected aftersale refund reference.' }
        $reference = [string]$row.refundId
        # An internal rights settlement has no payment service refund.
        if ($reference -cmatch '\Azero-[A-Za-z0-9_-]{1,80}\z') { continue }
        if ($reference -cnotmatch '\A[1-9][0-9]{0,18}\z' -or ($reference -as [long]) -eq $null) {
            throw 'Unexpected aftersale refund reference.'
        }
        if ($null -eq $firstCash) { $firstCash = $reference }
    }
    return $firstCash
}
