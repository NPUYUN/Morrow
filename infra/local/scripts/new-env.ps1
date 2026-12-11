param([string] $OutputPath)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$envPath = if ($OutputPath) { [IO.Path]::GetFullPath($OutputPath, $root) } else { Join-Path $root '.env' }
if (Test-Path -LiteralPath $envPath) { throw '.env already exists; it was left unchanged.' }
$templatePath = Join-Path $root '.env.example'
$content = Get-Content -LiteralPath $templatePath -Raw
function New-LocalHex([int] $Bytes = 32) {
    return [Convert]::ToHexString([System.Security.Cryptography.RandomNumberGenerator]::GetBytes($Bytes))
}
$values = @{
    'MYSQL_ROOT_PASSWORD' = New-LocalHex
    'MYSQL_APP_PASSWORD' = New-LocalHex
    'CANAL_PASSWORD' = New-LocalHex 16
    'REDIS_PASSWORD' = New-LocalHex
    'ELASTIC_PASSWORD' = New-LocalHex
    'MINIO_ROOT_PASSWORD' = New-LocalHex
    'NACOS_TOKEN_SECRET_KEY' = [Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
    'NACOS_IDENTITY_VALUE' = New-LocalHex
    'MORROW_FEIGN_KEY' = New-LocalHex 16
    'MORROW_FEIGN_SECRET' = New-LocalHex
    'MORROW_AUTH_SMS_HMAC_KEY' = New-LocalHex
    'SEATA_CONSOLE_PASSWORD' = New-LocalHex
    'SEATA_SECRET_KEY' = New-LocalHex
    'MORROW_DEMO_PASSWORD' = 'Morrow7' + (New-LocalHex 6)
    'MORROW_TEST_PASSWORD' = 'Morrow7' + (New-LocalHex 6)
    'MORROW_DEMO_SHOP_PASSWORD' = 'Shop7_' + (New-LocalHex 4)
    'MORROW_TEST_SHOP_PASSWORD' = 'Shop7_' + (New-LocalHex 4)
    'MORROW_PLATFORM_PASSWORD' = 'Admin7!' + (New-LocalHex 4)
    'MORROW_AUTH_FLOW_PASSWORD' = 'Auth7_' + (New-LocalHex 6)
    'MORROW_AUTH_FLOW_RESET_PASSWORD' = 'Reset7_' + (New-LocalHex 6)
}
foreach ($name in $values.Keys) { $content = [regex]::Replace($content, "(?m)^$name=.*$", "$name=$($values[$name])") }
if ($content -notmatch '(?m)^MORROW_COMPOSE_PROJECT=') { $content += "`nMORROW_COMPOSE_PROJECT=morrow-complete`n" }
New-Item -ItemType Directory -Force -Path ([IO.Path]::GetDirectoryName($envPath)) | Out-Null
[System.IO.File]::WriteAllText($envPath, $content, [System.Text.UTF8Encoding]::new($false))
if (-not $IsWindows) { & chmod 600 $envPath }
Write-Output 'Created the requested environment file with fresh local-only credentials; existing files were retained.'
