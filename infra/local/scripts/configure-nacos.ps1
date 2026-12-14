. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv

$base = 'http://127.0.0.1:8848/nacos'
$login = Invoke-RestMethod -Method Post -Uri "$base/v1/auth/login" -ContentType 'application/x-www-form-urlencoded' -Body @{
    username = $env:NACOS_USERNAME
    password = $env:NACOS_PASSWORD
}
if (-not $login.accessToken) { throw 'Nacos login succeeded without an access token.' }
$accessToken = [Uri]::EscapeDataString([string]$login.accessToken)

Get-ChildItem -LiteralPath (Join-Path $script:MorrowRepoRoot 'infra\local\nacos') -Filter '*.yml' -File | ForEach-Object {
    $body = @{
        dataId = $_.Name
        group = 'DEFAULT_GROUP'
        type = 'yaml'
        content = Get-Content -LiteralPath $_.FullName -Raw
    }
    $uri = "$base/v1/cs/configs?accessToken=$accessToken"
    $result = Invoke-RestMethod -Method Post -Uri $uri -ContentType 'application/x-www-form-urlencoded; charset=UTF-8' -Body $body
    if ($result -ne 'true') { throw "Nacos rejected configuration $($_.Name)." }
}
Write-Output 'Published local shared and per-service configuration to Nacos.'
