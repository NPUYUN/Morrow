. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv

$uri = "http://127.0.0.1:$($env:MORROW_ELASTIC_PORT)"
$basic = [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes("elastic:$env:ELASTIC_PASSWORD"))
$headers = @{ Authorization = "Basic $basic" }
$indexBody = Get-Content -LiteralPath (Join-Path $script:MorrowRepoRoot 'infra\local\elasticsearch\product-index.json') -Raw
$mapping = (ConvertFrom-Json -InputObject $indexBody).mappings | ConvertTo-Json -Depth 100 -Compress

try {
    Invoke-RestMethod -Method Put -Uri "$uri/product" -Headers $headers -ContentType 'application/json' -Body $indexBody | Out-Null
} catch {
    $message = $_.ErrorDetails.Message
    if ($message -notmatch 'resource_already_exists_exception') { throw "Failed to create the product index: $message" }
}
Invoke-RestMethod -Method Put -Uri "$uri/product/_mapping" -Headers $headers -ContentType 'application/json' -Body $mapping | Out-Null
Write-Output 'Product index mapping is present (including platform and merchant category IDs).'

$orderIndexBody = Get-Content -LiteralPath (Join-Path $script:MorrowRepoRoot 'infra\local\elasticsearch\order-index.json') -Raw
$orderMapping = (ConvertFrom-Json -InputObject $orderIndexBody).mappings | ConvertTo-Json -Depth 100 -Compress
$existingIndices = @(
    Invoke-RestMethod -Method Get -Uri "$uri/_cat/indices?format=json" -Headers $headers
)
$orderIndexExists = @($existingIndices | Where-Object { $_.index -eq 'order' }).Count -gt 0

if (-not $orderIndexExists) {
    Invoke-RestMethod -Method Put -Uri "$uri/order" -Headers $headers -ContentType 'application/json' -Body $orderIndexBody | Out-Null
    Write-Output 'Created order index with nested orderItems mapping.'
} else {
    $currentOrderMapping = Invoke-RestMethod -Method Get -Uri "$uri/order/_mapping" -Headers $headers
    $currentOrderProperties = $currentOrderMapping.order.mappings.properties
    $orderItemsProperty = $currentOrderProperties.PSObject.Properties['orderItems']
    if ($orderItemsProperty -and $orderItemsProperty.Value.type -ne 'nested') {
        throw 'Existing order index has a non-nested orderItems mapping. It was preserved; create a versioned order index, reindex, then review and switch an alias instead of deleting it.'
    }
    try {
        Invoke-RestMethod -Method Put -Uri "$uri/order/_mapping" -Headers $headers -ContentType 'application/json' -Body $orderMapping | Out-Null
    } catch {
        throw "Existing order index mapping is incompatible and was preserved. Create a versioned order index, reindex, and review an alias cutover; do not delete the current index. $($_.ErrorDetails.Message)"
    }
    Write-Output 'Verified order index mapping; existing documents were retained.'
}
