. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv

# Small running-backend check. Only synthetic logins and business reads;
# no seed reset, business writes, test-payment activation or fault injection.
$checks = [System.Collections.Generic.List[object]]::new()
$gaps = [System.Collections.Generic.List[string]]::new()
function Read-MorrowSmokeApi {
    param([string] $Label, [string] $Path, [string] $Token = '', [object] $Login = $null)
    $headers = @{ locale = 'zh_CN' }
    if ($Token) { $headers.Authorization = $Token }
    $args = @{ Uri = "http://127.0.0.1:8000$Path"; Headers = $headers; TimeoutSec = 30; Method = 'GET' }
    if ($Token) { $args.SkipHeaderValidation = $true }
    if ($null -ne $Login) {
        $args.Method = 'POST'
        $args.ContentType = 'application/json'
        $args.Body = ConvertTo-Json -InputObject $Login -Compress
    }
    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    try { $response = Invoke-RestMethod @args } catch { throw "$Label transport failure: $($_.Exception.Message)" }
    $watch.Stop()
    if ([string]$response.code -ne '00000') { throw "$Label failed (code $($response.code))." }
    $checks.Add([ordered]@{ name = $Label; code = '00000'; elapsedMs = $watch.ElapsedMilliseconds })
    return $response.data
}

Read-MorrowSmokeApi 'public-search' '/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=1' | Out-Null
Read-MorrowSmokeApi 'public-product' "/mall4cloud_product/ua/spu/prod_info?spuId=$($env:MORROW_DEMO_SPU_ID)" | Out-Null
foreach ($role in @(
    @{ name = 'consumer'; sysType = 0; principal = $env:MORROW_DEMO_PHONE; password = $env:MORROW_DEMO_PASSWORD },
    @{ name = 'merchant'; sysType = 1; principal = $env:MORROW_DEMO_SHOP_USERNAME; password = $env:MORROW_DEMO_SHOP_PASSWORD },
    @{ name = 'platform'; sysType = 2; principal = $env:MORROW_PLATFORM_USERNAME; password = $env:MORROW_PLATFORM_PASSWORD }
)) {
    $token = ''
    try {
        $login = Read-MorrowSmokeApi "$($role.name)-login" '/mall4cloud_auth/ua/login' -Login @{ principal = $role.principal; credentials = $role.password; sysType = $role.sysType }
        $token = [string]$login.accessToken
        if (-not $token) { throw 'Login returned no access token.' }
        if ($role.sysType -eq 0) {
            Read-MorrowSmokeApi 'consumer-cart' '/mall4cloud_product/a/shop_cart/info' $token | Out-Null
            $addresses = @(Read-MorrowSmokeApi 'consumer-addresses' '/mall4cloud_user/user_addr/list' $token)
            if ($addresses.Count -lt 1) { throw 'The seeded consumer address list was empty.' }
        } else {
            $session = Read-MorrowSmokeApi "$($role.name)-session" '/mall4cloud_rbac/session' $token
            $prefix = if ($role.sysType -eq 1) { 'm' } else { 'p' }
            if ('review:read' -in $session.permissions) {
                Read-MorrowSmokeApi "$($role.name)-reviews" "/mall4cloud_product/$prefix/reviews/page?pageNum=1&pageSize=10" $token | Out-Null
            } else { $gaps.Add("$($role.name): review:read not granted to the seeded demo role") }
            if ($role.sysType -eq 1 -and 'aftersale:read' -in $session.permissions) {
                $page = Read-MorrowSmokeApi 'merchant-aftersales' '/mall4cloud_order/m/aftersales/page?pageNum=1&pageSize=10' $token
                $withRefund = @($page.list | Where-Object { $_.refundId } | Select-Object -First 1)
                if ($withRefund.Count -gt 0) {
                    Read-MorrowSmokeApi 'merchant-refund-read' "/mall4cloud_payment/m/refunds/$($withRefund[0].refundId)" $token | Out-Null
                }
            } elseif ($role.sysType -eq 1) {
                $gaps.Add('merchant: aftersale:read not granted; refund/evidence reads require an authorized management account')
            }
        }
    } finally {
        if ($token) { Read-MorrowSmokeApi "$($role.name)-logout" '/mall4cloud_auth/login_out' $token -Login @{} | Out-Null }
        $token = $null
        $login = $null
    }
}
$status = if ($gaps.Count) { 'PASS_WITH_GAPS' } else { 'PASS' }
$manifestPath = Join-Path $script:MorrowRuntimeRoot 'backend-pids.json'
$runtimeFingerprints = @()
if (Test-Path -LiteralPath $manifestPath) {
    $manifest = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json
    $runtimeFingerprints = @($manifest.PSObject.Properties.Value | ForEach-Object {
        if ($_.PSObject.Properties['sourceFingerprint']) { $_.sourceFingerprint }
    } | Sort-Object -Unique)
}
$report = [ordered]@{ date = [DateTime]::UtcNow.ToString('o'); status = $status; checks = $checks; gaps = $gaps; runtimeFingerprints = $runtimeFingerprints; businessWrites = $false; concurrentBenchmark = $false }
$path = Join-Path $script:MorrowRuntimeRoot 'smoke-readonly.json'
$report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $path -Encoding utf8
Write-Output "$status $($checks.Count) running-backend checks; $($gaps.Count) permission gaps; report: $path"
