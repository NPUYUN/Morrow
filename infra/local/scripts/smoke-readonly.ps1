[CmdletBinding()]
param(
    [ValidateSet('seed', 'management-demo')]
    [string] $Context = 'seed'
)

. (Join-Path $PSScriptRoot 'common.ps1')
. (Join-Path $PSScriptRoot 'merchant-read-checks.ps1')
Import-MorrowEnv

# Small running-backend check. Only synthetic logins and business reads;
# no seed reset, business writes, test-payment activation or fault injection.
$checks = [System.Collections.Generic.List[object]]::new()
$gaps = [System.Collections.Generic.List[string]]::new()
$expectedDenials = [System.Collections.Generic.List[object]]::new()
function Read-MorrowSmokeApi {
    param(
        [string] $Label,
        [string] $Path,
        [string] $Token = '',
        [object] $Login = $null,
        [int] $ExpectedStatus = 200,
        [string] $ExpectedCode = '00000'
    )
    $headers = @{ locale = 'zh_CN' }
    if ($Token) { $headers.Authorization = $Token }
    $requestArgs = @{ Uri = "http://127.0.0.1:8000$Path"; Headers = $headers; TimeoutSec = 30; Method = 'GET' }
    if ($Token) { $requestArgs.SkipHeaderValidation = $true }
    if ($null -ne $Login) {
        $requestArgs.Method = 'POST'
        $requestArgs.ContentType = 'application/json'
        $requestArgs.Body = ConvertTo-Json -InputObject $Login -Compress
    }
    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    try { $response = Invoke-WebRequest @requestArgs -SkipHttpErrorCheck } catch { throw "$Label transport failure." }
    $watch.Stop()
    try { $envelope = $response.Content | ConvertFrom-Json -Depth 30 } catch { throw "$Label returned invalid JSON." }
    $status = [int]$response.StatusCode
    $code = [string]$envelope.code
    if ($status -ne $ExpectedStatus -or $code -ne $ExpectedCode) {
        throw "$Label unexpected HTTP/code result ($status/$code)."
    }
    $entry = [ordered]@{ name = $Label; httpStatus = $status; code = $code; elapsedMs = $watch.ElapsedMilliseconds }
    if ($ExpectedStatus -eq 200) { $checks.Add($entry) }
    else { $expectedDenials.Add($entry) }
    return $envelope.data
}

function Test-MorrowMerchantLists {
    param($Session, [string] $Token)
    $resources = @(
        @{ name = 'products'; path = '/mall4cloud_product/admin/spu/page'; read = @('product:read', 'product:product:page') },
        @{ name = 'employees'; path = '/mall4cloud_multishop/m/shop_user/page'; read = @('m-staff:read', 'admin:shopUser:read', 'adm-user:read', 'p-user:read') }
    )
    foreach ($resource in $resources) {
        $label = 'merchant-' + $resource.name
        if (-not ($resource.read | Where-Object { $_ -in $Session.permissions })) {
            $gaps.Add("$label read permission missing")
            continue
        }
        $page = Read-MorrowSmokeApi $label ($resource.path + '?pageNum=1&pageSize=20') $Token
        Assert-MorrowMerchantPage $label $page $Session.tenantId
        if (-not $page.list.Count) { $gaps.Add("$label empty page; ownership unverified") }
    }
}

function Save-MorrowSmokeReport {
    param([string] $Status)
    $manifestPath = Join-Path $script:MorrowRuntimeRoot 'backend-pids.json'
    $runtimeFingerprints = @()
    if (Test-Path -LiteralPath $manifestPath) {
        $manifest = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json
        $runtimeFingerprints = @($manifest.PSObject.Properties.Value | ForEach-Object {
            if ($_.PSObject.Properties['sourceFingerprint']) { $_.sourceFingerprint }
        } | Sort-Object -Unique)
    }
    $report = [ordered]@{
        date = [DateTime]::UtcNow.ToString('o')
        context = $Context
        status = $Status
        checks = $checks
        gaps = $gaps
        expectedDenials = $expectedDenials
        runtimeFingerprints = $runtimeFingerprints
        businessWrites = $false
        concurrentBenchmark = $false
    }
    $path = Join-Path $script:MorrowRuntimeRoot 'smoke-readonly.json'
    $report | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $path -Encoding utf8
    Write-Output "$Status $($checks.Count) running-backend reads; $($gaps.Count) permission gaps; $($expectedDenials.Count) expected denials; report: $path"
}

if ($Context -eq 'management-demo') {
    $contextPath = Join-Path $script:MorrowRuntimeRoot 'management-demo-context.json'
    $samplesPath = Join-Path $script:MorrowRuntimeRoot 'management-demo-reviews.json'
    if (-not (Test-Path -LiteralPath $contextPath)) {
        Save-MorrowSmokeReport 'NOT_RUN'
        return
    }
    $demoContext = Get-Content -LiteralPath $contextPath -Raw | ConvertFrom-Json
    $actors = $demoContext.actors
    $actorNames = @('merchantManager', 'merchantReader', 'foreignMerchant', 'platformAuditor', 'platformRestricted', 'consumerOwner')
    foreach ($actorName in $actorNames) {
        if (-not $actors.PSObject.Properties[$actorName]) { throw "Management context is missing actor $actorName." }
    }
    $sampleManifest = $null
    if (Test-Path -LiteralPath $samplesPath) {
        $sampleManifest = Get-Content -LiteralPath $samplesPath -Raw | ConvertFrom-Json
        if ($sampleManifest.datasetId -and $sampleManifest.datasetId -ne $demoContext.datasetId) {
            throw 'Management review manifest datasetId does not match the context.'
        }
    }
    $sampleReplyId = ''
    $sampleAuditId = ''
    if ($null -ne $sampleManifest -and $null -ne $sampleManifest.reviews) {
        if ($sampleManifest.reviews.merchantReply.reviewId) { $sampleReplyId = [string]$sampleManifest.reviews.merchantReply.reviewId }
        if ($sampleManifest.reviews.platformAudit.reviewId) { $sampleAuditId = [string]$sampleManifest.reviews.platformAudit.reviewId }
    }
    $actorSpecs = @(
        @{ name = 'merchantManager'; sysType = 1 },
        @{ name = 'merchantReader'; sysType = 1 },
        @{ name = 'foreignMerchant'; sysType = 1 },
        @{ name = 'platformAuditor'; sysType = 2 },
        @{ name = 'platformRestricted'; sysType = 2 },
        @{ name = 'consumerOwner'; sysType = 0 }
    )
    $tokens = @{}
    try {
        foreach ($spec in $actorSpecs) {
            $actor = $actors.($spec.name)
            $principal = if ($actor.principal) { [string]$actor.principal } elseif ($actor.username) { [string]$actor.username } else { [string]$actor.account }
            $passwordKey = [string]$actor.passwordEnvKey
            if (-not $principal -or -not $passwordKey) { throw "Management actor $($spec.name) has incomplete login context." }
            $password = [Environment]::GetEnvironmentVariable($passwordKey)
            if (-not $password) { throw "Credential is unavailable for management actor $($spec.name)." }
            $login = Read-MorrowSmokeApi "$($spec.name)-login" '/mall4cloud_auth/ua/login' -Login @{ principal = $principal; credentials = $password; sysType = $spec.sysType }
            $tokens[$spec.name] = [string]$login.accessToken
            if (-not $tokens[$spec.name] -or [int]$login.sysType -ne $spec.sysType) { throw "$($spec.name) login returned an invalid identity." }
            $session = Read-MorrowSmokeApi "$($spec.name)-session" '/mall4cloud_rbac/session' $tokens[$spec.name]
            if ([int]$session.sysType -ne $spec.sysType) { throw "$($spec.name) permission session identity mismatch." }
            $permissions = @($session.permissions)
            switch ($spec.name) {
                'merchantManager' {
                    Test-MorrowMerchantLists $session $tokens[$spec.name]
                    if ('review:read' -in $permissions) {
                        Read-MorrowSmokeApi 'merchant-manager-review-page' '/mall4cloud_product/m/reviews/page?pageNum=1&pageSize=10' $tokens[$spec.name] | Out-Null
                        if ($sampleReplyId) { Read-MorrowSmokeApi 'merchant-manager-review-detail' "/mall4cloud_product/m/reviews/$sampleReplyId" $tokens[$spec.name] | Out-Null }
                    } else { $gaps.Add('merchantManager: review:read is not granted') }
                    if ('review:reply' -notin $permissions) { $gaps.Add('merchantManager: review:reply is not granted') }
                }
                'merchantReader' {
                    if ('review:read' -in $permissions) { Read-MorrowSmokeApi 'merchant-reader-review-page' '/mall4cloud_product/m/reviews/page?pageNum=1&pageSize=1' $tokens[$spec.name] | Out-Null }
                    else { $gaps.Add('merchantReader: review:read is not granted') }
                    if ('review:reply' -in $permissions) { $gaps.Add('merchantReader unexpectedly has review:reply') }
                }
                'foreignMerchant' {
                    if ('review:read' -in $permissions) {
                        Read-MorrowSmokeApi 'foreign-merchant-own-review-page' '/mall4cloud_product/m/reviews/page?pageNum=1&pageSize=1' $tokens[$spec.name] | Out-Null
                        if ($sampleReplyId) { Read-MorrowSmokeApi 'foreign-shop-review-hidden' "/mall4cloud_product/m/reviews/$sampleReplyId" $tokens[$spec.name] $null 404 'NOT_FOUND' | Out-Null }
                    } else { $gaps.Add('foreignMerchant: review:read is not granted') }
                }
                'platformAuditor' {
                    if ('review:audit' -in $permissions) {
                        Read-MorrowSmokeApi 'platform-auditor-review-page' '/mall4cloud_product/p/reviews/page?pageNum=1&pageSize=10&status=PENDING' $tokens[$spec.name] | Out-Null
                        if ($sampleAuditId) { Read-MorrowSmokeApi 'platform-auditor-review-detail' "/mall4cloud_product/p/reviews/$sampleAuditId" $tokens[$spec.name] | Out-Null }
                    } else { $gaps.Add('platformAuditor: review:audit is not granted') }
                    if ('review:read' -in $permissions) { $gaps.Add('platformAuditor unexpectedly has merchant review:read') }
                    Read-MorrowSmokeApi 'platform-auditor-cannot-read-merchant-reviews' '/mall4cloud_product/m/reviews/page?pageNum=1&pageSize=1' $tokens[$spec.name] $null 403 'FORBIDDEN' | Out-Null
                }
                'platformRestricted' {
                    if ('review:audit' -in $permissions) { $gaps.Add('platformRestricted unexpectedly has review:audit') }
                    else { Read-MorrowSmokeApi 'platform-without-audit-denied' '/mall4cloud_product/p/reviews/page?pageNum=1&pageSize=1' $tokens[$spec.name] $null 403 'FORBIDDEN' | Out-Null }
                }
                'consumerOwner' {
                    Read-MorrowSmokeApi 'consumer-cannot-read-platform-reviews' '/mall4cloud_product/p/reviews/page?pageNum=1&pageSize=1' $tokens[$spec.name] $null 403 'FORBIDDEN' | Out-Null
                    Read-MorrowSmokeApi 'consumer-cannot-read-merchant-reviews' '/mall4cloud_product/m/reviews/page?pageNum=1&pageSize=1' $tokens[$spec.name] $null 403 'FORBIDDEN' | Out-Null
                }
            }
        }
    } finally {
        foreach ($actorName in @($tokens.Keys)) {
            try { Read-MorrowSmokeApi "$actorName-logout" '/mall4cloud_auth/login_out' $tokens[$actorName] -Login @{} | Out-Null } catch { }
            $tokens[$actorName] = $null
        }
    }
    $status = if ($gaps.Count) { 'PASS_WITH_GAPS' } else { 'PASS' }
    Save-MorrowSmokeReport $status
    return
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
            if ($role.sysType -eq 1) {
                Test-MorrowMerchantLists $session $token
                if ('review:read' -in $session.permissions) {
                    Read-MorrowSmokeApi 'merchant-reviews' '/mall4cloud_product/m/reviews/page?pageNum=1&pageSize=10' $token | Out-Null
                } else { $gaps.Add('merchant: review:read not granted to the seeded demo role') }
            } elseif ($role.sysType -eq 2) {
                if ('review:audit' -in $session.permissions) {
                    Read-MorrowSmokeApi 'platform-reviews' '/mall4cloud_product/p/reviews/page?pageNum=1&pageSize=10' $token | Out-Null
                } else { $gaps.Add('platform: review:audit not granted to the seeded restricted role') }
            }
            if ($role.sysType -eq 1 -and 'aftersale:read' -in $session.permissions) {
                $page = Read-MorrowSmokeApi 'merchant-aftersales' '/mall4cloud_order/m/aftersales/page?pageNum=1&pageSize=10' $token
                Assert-MorrowMerchantPage 'merchant-aftersales' $page $session.tenantId
                if (-not $page.list.Count) { $gaps.Add('merchant-aftersales empty page; refund references unverified') }
                $cashId = Get-MorrowCashRefundId $page.list
                if ($cashId) {
                    Read-MorrowSmokeApi 'merchant-refund-read' "/mall4cloud_payment/m/refunds/$cashId" $token | Out-Null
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
Save-MorrowSmokeReport $status
