. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv

$uri = 'http://127.0.0.1:9200'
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
