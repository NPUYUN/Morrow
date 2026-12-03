. (Join-Path $PSScriptRoot 'common.ps1')
Import-MorrowEnv
& (Join-Path $PSScriptRoot 'seed-demo.ps1')

# This script targets a dedicated local Redis. Clear only its short-lived login
# throttle counters for synthetic requests so repeated acceptance runs stay deterministic.
$hashProvider = [System.Security.Cryptography.SHA256]::Create()
try {
    $demoPhoneHash = [System.BitConverter]::ToString($hashProvider.ComputeHash([Text.Encoding]::UTF8.GetBytes($env:MORROW_DEMO_PHONE))).Replace('-', '').ToLowerInvariant()
    $testPhoneHash = [System.BitConverter]::ToString($hashProvider.ComputeHash([Text.Encoding]::UTF8.GetBytes($env:MORROW_TEST_PHONE))).Replace('-', '').ToLowerInvariant()
} finally { $hashProvider.Dispose() }
$syntheticPrincipalRateKeys = @("auth:login:rate:principal:0:$demoPhoneHash", "auth:login:rate:principal:0:$testPhoneHash")
Invoke-MorrowCompose -ComposeArgs @(
    'exec', '-T', 'redis', 'sh', '-c',
    'export REDISCLI_AUTH="$REDIS_PASSWORD"; keys=$(redis-cli --raw --scan --pattern "auth:login:rate:ip:*"); [ -z "$keys" ] || printf "%s\n" "$keys" | xargs -r redis-cli DEL'
) | Out-Null
Invoke-MorrowCompose -ComposeArgs (@('exec', '-T', 'redis', 'sh', '-c', 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli DEL "$@"', 'sh') + $syntheticPrincipalRateKeys) | Out-Null

$gateway = 'http://127.0.0.1:8000'
function Invoke-MorrowApi {
    param([string] $Method, [string] $Path, [object] $Body, [string] $Token)
    $headers = @{ locale = 'zh_CN' }
    if ($Token) { $headers.Authorization = $Token }
    $invoke = @{ Method = $Method; Uri = "$gateway$Path"; Headers = $headers; TimeoutSec = 30 }
    if ($Token -and (Get-Command Invoke-RestMethod).Parameters.ContainsKey('SkipHeaderValidation')) {
        $invoke.SkipHeaderValidation = $true
    }
    if ($null -ne $Body) { $invoke.ContentType = 'application/json'; $invoke.Body = ConvertTo-Json -InputObject $Body -Depth 20 -Compress }
    return Invoke-RestMethod @invoke
}
function Assert-MorrowSuccess {
    param([object] $Response, [string] $Label)
    if ([string]$Response.code -ne '00000') { throw "$Label failed: $($Response.msg) (code $($Response.code))." }
    return $Response.data
}
function Assert-MorrowRejected {
    param([scriptblock] $Request, [string] $Label)
    try {
        $response = & $Request
        if ($response -and [string]$response.code -ne '00000') { return $response }
        throw "$Label unexpectedly succeeded."
    } catch {
        if ($_.Exception.Message -eq "$Label unexpectedly succeeded.") { throw }
        $status = 0
        if ($_.Exception.Response -and $_.Exception.Response.StatusCode) {
            $status = [int]$_.Exception.Response.StatusCode
        }
        if ($status -in @(400, 401, 403, 404, 422)) { return $null }
        throw "$Label failed with an unexpected transport or server error: $($_.Exception.Message)"
    }
}
function Invoke-MorrowRawApi {
    param([string] $Method, [string] $Path, [string] $Json, [string] $Token)
    $headers = @{ locale = 'zh_CN' }
    if ($Token) { $headers.Authorization = $Token }
    $invoke = @{ Method = $Method; Uri = "$gateway$Path"; Headers = $headers; TimeoutSec = 30; ContentType = 'application/json'; Body = $Json }
    if ($Token -and (Get-Command Invoke-RestMethod).Parameters.ContainsKey('SkipHeaderValidation')) {
        $invoke.SkipHeaderValidation = $true
    }
    return Invoke-RestMethod @invoke
}
function Set-MorrowDemoAccountStatus {
    param([int] $Status, [string] $Token)
    $headers = @{ locale = 'zh_CN'; Authorization = $Token }
    $headers[$env:MORROW_FEIGN_KEY] = $env:MORROW_FEIGN_SECRET
    $body = @{
        username = $env:MORROW_DEMO_PHONE
        sysType = 0
        userId = [long]$env:MORROW_DEMO_USER_ID
        status = $Status
        tenantId = 0
        isAdmin = 0
    }
    $invoke = @{
        Method = 'PUT'
        Uri = "$gateway/mall4cloud_auth/feign/account/status"
        Headers = $headers
        ContentType = 'application/json'
        Body = ConvertTo-Json -InputObject $body -Compress
        TimeoutSec = 30
    }
    if ((Get-Command Invoke-RestMethod).Parameters.ContainsKey('SkipHeaderValidation')) {
        $invoke.SkipHeaderValidation = $true
    }
    $response = Invoke-RestMethod @invoke
    Assert-MorrowSuccess $response "synthetic consumer status update to $Status" | Out-Null
}
function Get-SearchData {
    param([string] $Query)
    $response = Invoke-MorrowApi -Method GET -Path "/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=20&$Query" -Body $null -Token ''
    return Assert-MorrowSuccess $response "API-01 search $Query"
}
function Wait-SearchTotal {
    param([string] $Query, [long] $Expected, [bool] $ShouldExist = $true)
    $until = [DateTime]::UtcNow.AddSeconds(180)
    do {
        $data = Get-SearchData $Query
        $valid = if ($ShouldExist) { [long]$data.total -eq $Expected } else { [long]$data.total -ne $Expected }
        if ($valid) { return $data }
        Start-Sleep -Seconds 3
    } while ([DateTime]::UtcNow -lt $until)
    throw "Search sync did not reach expected state for '$Query'; last total was $($data.total)."
}
function Get-CartItems {
    param([object] $CartData)
    $items = @()
    foreach ($shop in @($CartData.shopCarts)) { $items += @($shop.shopCartItem) }
    return $items
}

$demoSpu = [string]$env:MORROW_DEMO_SPU_ID
$demoSku = [string]$env:MORROW_DEMO_SKU_ID
$secondaryA = '9910000001102'
$secondaryB = '9910000001105'
$tertiaryA = '9910000001103'
$primary = '9910000001101'

# API-01 hierarchy, sibling isolation, off-shelf filtering, amount, stock, sort, and pagination.
$primaryResults = Wait-SearchTotal "primaryCategoryId=$primary" 3
$secondaryResults = Wait-SearchTotal "secondaryCategoryId=$secondaryA" 2
$siblingResults = Wait-SearchTotal "secondaryCategoryId=$secondaryB" 1
$tertiaryResults = Wait-SearchTotal "categoryId=$tertiaryA" 1
if (@($secondaryResults.list[0].spus | Where-Object { [string]$_.spuId -eq '9910000000115' }).Count -ne 0) { throw 'Sibling category product leaked into the secondary category result.' }
$demoSearchProduct = @($secondaryResults.list[0].spus | Where-Object { [string]$_.spuId -eq $demoSpu }) | Select-Object -First 1
if ([string]$demoSearchProduct.spuName -ne 'Java数据库基础课程') { throw 'Search index did not return the expected UTF-8 demo product name.' }
$priceResults = Get-SearchData 'minPrice=19900&maxPrice=19900&hasStock=1'
if ([long]$priceResults.total -ne 1) { throw 'Exact-cent price and in-stock filter returned an unexpected total.' }
$zeroStockResults = Get-SearchData 'minPrice=15900&maxPrice=15900&hasStock=0'
if ([long]$zeroStockResults.total -ne 1) { throw 'Zero-stock filter returned an unexpected total.' }
foreach ($sort in 1..5) {
    $sortCheck = Get-SearchData "secondaryCategoryId=$secondaryA&sort=$sort"
    if ([long]$sortCheck.total -ne 2) { throw "Sort option $sort changed the filtered result count." }
}
$sortResults = Get-SearchData "secondaryCategoryId=$secondaryA&sort=5"
$sortedPrices = @($sortResults.list[0].spus | ForEach-Object { [long]$_.priceFee })
if ($sortedPrices.Count -lt 2 -or $sortedPrices[0] -gt $sortedPrices[-1]) { throw 'Ascending price sort did not preserve the requested ordering.' }
$reversePrices = @(Get-SearchData "secondaryCategoryId=$secondaryA&sort=4" | ForEach-Object { $_.list[0].spus | ForEach-Object { [long]$_.priceFee } })
if ($reversePrices.Count -lt 2 -or $reversePrices[0] -lt $reversePrices[-1]) { throw 'Descending price sort did not preserve the requested ordering.' }
$pageResults = Invoke-MorrowApi -Method GET -Path "/mall4cloud_search/ua/search/simple_page?pageNum=1&pageSize=1&primaryCategoryId=$primary" -Body $null -Token '' | ForEach-Object { Assert-MorrowSuccess $_ 'API-01 pagination' }
if (@($pageResults.list[0].spus).Count -ne 1 -or [long]$pageResults.total -ne 3 -or [long]$pageResults.pages -ne 3) { throw 'API-01 pagination response is inconsistent.' }
Write-Output 'PASS API-01: primary 3, secondary 2, sibling 1, tertiary 1; off-shelf excluded; integer-cent price, in/zero stock, sort 1–5, and pagination verified.'

$categories = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/ua/category/shop_category_list?shopId=0' $null '') 'API-02'
$platformPrimary = @($categories | Where-Object { [string]$_.categoryId -eq $primary }) | Select-Object -First 1
$platformSecondary = @($platformPrimary.categories | Where-Object { [string]$_.categoryId -eq $secondaryA }) | Select-Object -First 1
if (-not $platformSecondary -or [string]$platformSecondary.name -ne '软件开发') { throw 'API-02 did not expose the expected UTF-8 secondary category under its platform parent.' }
Write-Output 'PASS API-02: three-level platform category data is visible through the gateway.'

$hot = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_multishop/ua/app/hot_search/list?shopId=0' $null '') 'API-03'
if (@($hot | Where-Object { $_.content -eq 'Java数据库基础课程' }).Count -ne 1) { throw 'API-03 demo hot search was not returned.' }
Write-Output 'PASS API-03: demo hot search is visible through the gateway.'

$banners = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_multishop/ua/index_img/list?shopId=0' $null '') 'API-04'
if (@($banners | Where-Object { [string]$_.spuId -eq $demoSpu }).Count -ne 1) { throw 'API-04 did not return the associated demo banner.' }
Write-Output 'PASS API-04: demo index image and associated SPU are visible through the gateway.'

$product = Assert-MorrowSuccess (Invoke-MorrowApi GET "/mall4cloud_product/ua/spu/prod_info?spuId=$demoSpu" $null '') 'API-05'
if ([string]$product.spuId -ne $demoSpu -or [string]$product.name -ne 'Java数据库基础课程' -or @($product.skus | Where-Object { [string]$_.skuId -eq $demoSku }).Count -ne 1) { throw 'API-05 demo product name or SKU fields are incomplete.' }
Write-Output 'PASS API-05: product detail is read from the running backend and MySQL.'

$shopPage = Assert-MorrowSuccess (Invoke-MorrowApi GET "/mall4cloud_search/ua/search/page?pageNum=1&pageSize=20&shopId=$($env:MORROW_DEMO_SHOP_ID)" $null '') 'merchant category aggregation'
if (@($shopPage.list[0].categorys | Where-Object { [string]$_.categoryId -eq '9910000001202' }).Count -ne 1) { throw 'Merchant search aggregation used the platform category field instead of the merchant taxonomy.' }
Write-Output 'PASS merchant taxonomy: ES aggregation uses shopSecondaryCategoryId independently of platform categories.'

$login = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = $env:MORROW_DEMO_PHONE; credentials = $env:MORROW_DEMO_PASSWORD; sysType = 0 } '') 'API-06 consumer phone login'
$token = [string]$login.accessToken
if (-not $token) { throw 'API-06 did not return an access token for the phone account.' }
Write-Output 'PASS API-06: synthetic consumer phone login returned an access token.'

$demoAddresses = @(Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_user/user_addr/list' $null $token) 'consumer address route')
if (@($demoAddresses).Count -lt 1) { throw 'The demo consumer has no address visible through the user gateway route.' }
Write-Output 'PASS user route: consumer address list is available through the gateway.'

$cartResponse = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08'
$prior = @(Get-CartItems $cartResponse | Where-Object { [string]$_.skuId -eq $demoSku })
if ($prior.Count -gt 0) {
    $oldIds = @($prior | ForEach-Object { [long]$_.cartItemId })
    Invoke-MorrowApi DELETE '/mall4cloud_product/a/shop_cart/delete_item' ([long[]]$oldIds) $token | Out-Null
}
$change = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = 1 } $token) 'API-09'
$cart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08 after add'
$added = @(Get-CartItems $cart | Where-Object { [string]$_.skuId -eq $demoSku })
if ($added.Count -ne 1 -or [int]$added[0].count -ne 1) { throw 'API-09 add was not reflected in API-08.' }
$cartItemId = [long]$added[0].cartItemId
$detailForStock = Assert-MorrowSuccess (Invoke-MorrowApi GET "/mall4cloud_product/ua/spu/prod_info?spuId=$demoSpu" $null '') 'API-05 stock detail'
$detailSku = @($detailForStock.skus | Where-Object { [string]$_.skuId -eq $demoSku }) | Select-Object -First 1
if ([int]$detailSku.stock -ne 4) { throw "Demo SKU should have four available items before cart checks; observed $($detailSku.stock). Run the guarded explicit inventory reset when no fixture orders exist." }
Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = 2 } $token) 'API-09 increment from one to three' | Out-Null
Assert-MorrowRejected { Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = 2 } $token } 'API-09 reject three plus two when stock is four' | Out-Null
Assert-MorrowRejected { Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = 0 } $token } 'API-09 reject zero delta' | Out-Null
Assert-MorrowRejected { Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = -4 } $token } 'API-09 reject decrement below zero' | Out-Null
Assert-MorrowRejected { Invoke-MorrowRawApi POST '/mall4cloud_product/a/shop_cart/change_item' "{`"spuId`":$demoSpu,`"skuId`":$demoSku,`"count`":1.5}" $token } 'API-09 reject fractional count' | Out-Null
Assert-MorrowRejected { Invoke-MorrowRawApi POST '/mall4cloud_product/a/shop_cart/change_item' "{`"spuId`":$demoSpu,`"skuId`":$demoSku,`"count`":2147483648}" $token } 'API-09 reject overflowing count' | Out-Null
Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = -2 } $token) 'API-09 signed decrement' | Out-Null
$cart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08 after decrement'
$added = @(Get-CartItems $cart | Where-Object { [string]$_.skuId -eq $demoSku })
if ($added.Count -ne 1 -or [int]$added[0].count -ne 1) { throw 'Signed decrement did not reduce the cart quantity from three to one.' }
Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = -1 } $token) 'API-09 legacy decrement to zero' | Out-Null
$cart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08 after legacy zero decrement'
if (@(Get-CartItems $cart | Where-Object { [string]$_.skuId -eq $demoSku }).Count -ne 0) { throw 'Legacy decrement to zero did not remove the cart row.' }
Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = 1 } $token) 'API-09 restore one cart item' | Out-Null
$cart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08 before cross-user test'
$added = @(Get-CartItems $cart | Where-Object { [string]$_.skuId -eq $demoSku }) | Select-Object -First 1
$cartItemId = [long]$added.cartItemId

$otherLogin = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = $env:MORROW_TEST_PHONE; credentials = $env:MORROW_DEMO_PASSWORD; sysType = 0 } '') 'second consumer phone login'
$otherToken = [string]$otherLogin.accessToken
$otherAddresses = @(Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_user/user_addr/list' $null $otherToken) 'second consumer address route')
if (@($otherAddresses).Count -lt 1 -or @($otherAddresses | Where-Object { [string]$_.addrId -eq [string]$demoAddresses[0].addrId }).Count -gt 0) { throw 'The second consumer address list is missing its own address or leaked the first consumer address.' }
Assert-MorrowRejected { Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/check_items' @(@{ shopCartItemId = $cartItemId; isChecked = 0 }) $otherToken } 'cross-user cart selection' | Out-Null
Assert-MorrowRejected { Invoke-MorrowApi DELETE '/mall4cloud_product/a/shop_cart/delete_item' ([long[]]@($cartItemId)) $otherToken } 'cross-user cart deletion' | Out-Null
Assert-MorrowRejected { Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = 1; shopCartItemId = $cartItemId } $otherToken } 'cross-user cart increment' | Out-Null
$cart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08 after cross-user rejection'
$added = @(Get-CartItems $cart | Where-Object { [string]$_.skuId -eq $demoSku }) | Select-Object -First 1
if ([int]$added.count -ne 1) { throw 'A rejected cross-user cart operation changed the owner cart.' }

# Five bad passwords lock the second synthetic consumer for fifteen minutes; clear only this synthetic lock afterward.
1..5 | ForEach-Object {
    Assert-MorrowRejected { Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = $env:MORROW_TEST_PHONE; credentials = 'wrongpass1'; sysType = 0 } '' } "wrong password attempt $_" | Out-Null
}
$sha = [System.Security.Cryptography.SHA256]::Create()
try { $phoneHash = [System.BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($env:MORROW_TEST_PHONE))).Replace('-', '').ToLowerInvariant() }
finally { $sha.Dispose() }
$lockKey = "auth:login:locked:0:$phoneHash"
$failureKey = "auth:login:fail:0:$phoneHash"
$sha = [System.Security.Cryptography.SHA256]::Create()
try { $loopbackHash = [System.BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes('127.0.0.1'))).Replace('-', '').ToLowerInvariant() }
finally { $sha.Dispose() }
$ipRateKey = "auth:login:rate:ip:$loopbackHash"
$principalRateKey = "auth:login:rate:principal:0:$phoneHash"
# The verification run itself makes several logins. Remove only the local
# synthetic principal and loopback rate counters so the 5-attempt lock test is deterministic.
Invoke-MorrowCompose -ComposeArgs @('exec', '-T', 'redis', 'sh', '-c', 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli DEL "$@"', 'sh', $lockKey, $failureKey, $ipRateKey, $principalRateKey) | Out-Null
1..5 | ForEach-Object {
    $wrongLogin = Assert-MorrowRejected { Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = $env:MORROW_TEST_PHONE; credentials = 'wrongpass1'; sysType = 0 } '' } "wrong password attempt $_"
    $expectedMessage = if ($_ -eq 5) { '临时锁定' } else { '用户名或密码不正确' }
    if (-not $wrongLogin -or [string]$wrongLogin.msg -notmatch $expectedMessage) {
        throw "Wrong-password attempt $_ did not return the expected authentication response."
    }
}
$ttl = Invoke-MorrowCompose -ComposeArgs @('exec', '-T', 'redis', 'sh', '-c', 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli TTL "$1"', 'sh', $lockKey)
if ([int](@($ttl)[-1]) -lt 840) { throw "The consumer login lock did not retain an approximately fifteen-minute TTL (observed $(@($ttl)[-1]) seconds)." }
Assert-MorrowRejected { Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = $env:MORROW_TEST_PHONE; credentials = $env:MORROW_DEMO_PASSWORD; sysType = 0 } '' } 'locked consumer login' | Out-Null
Invoke-MorrowCompose -ComposeArgs @('exec', '-T', 'redis', 'sh', '-c', 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli DEL "$@"', 'sh', $lockKey, $failureKey, $ipRateKey, $principalRateKey) | Out-Null
$otherLogin = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = $env:MORROW_TEST_PHONE; credentials = $env:MORROW_DEMO_PASSWORD; sysType = 0 } '') 'consumer login after local test lock cleanup'
$otherToken = [string]$otherLogin.accessToken
Write-Output 'PASS auth and identity: both phone accounts and addresses are separate; five wrong passwords set a 15-minute lock; cross-user cart mutations are rejected.'

# Use the real checkout quote to confirm both active shops are present; this creates no order or stock reservation.
Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = 9910000000113L; skuId = 9910000000114L; count = 1 } $token) 'add second-shop product'
$cart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'cart before multi-shop quote'
$crossShopItems = @(Get-CartItems $cart | Where-Object { [string]$_.skuId -in @($demoSku, '9910000000114') })
if (@($crossShopItems | Select-Object -ExpandProperty shopId -Unique).Count -ne 2) { throw 'The seeded cart products do not belong to two distinct tradeable shops.' }
$quoteBody = @{ cartItemIds = [string[]]@($crossShopItems | ForEach-Object { [string]$_.cartItemId }); addressId = [string]$demoAddresses[0].addrId }
$quote = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_order/a/checkout/quote' $quoteBody $token) 'cross-shop order quote route'
if (@($quote.shops).Count -ne 2) { throw 'The order service did not produce one quote shop group for each demo seller.' }
$foreignAddressBody = @{ cartItemIds = [string[]]@($crossShopItems | ForEach-Object { [string]$_.cartItemId }); addressId = [string]$otherAddresses[0].addrId }
Assert-MorrowRejected { Invoke-MorrowApi POST '/mall4cloud_order/a/checkout/quote' $foreignAddressBody $token } 'cross-user address in checkout quote' | Out-Null
Write-Output 'PASS order route: two-shop checkout quote succeeded; another consumer address was rejected without submitting an order.'

$paymentProbe = Invoke-MorrowApi POST '/mall4cloud_payment/pay/order' @{} $token
if ([string]$paymentProbe.code -eq '00000' -or [string]$paymentProbe.msg -notmatch '旧支付入口已停用') { throw 'The payment gateway route did not reach the server-side retired-entry response.' }
Write-Output 'PASS payment route: gateway reached the payment service; retired legacy payment entry remains server-disabled.'

$otherShopCartItem = @($crossShopItems | Where-Object { [string]$_.skuId -eq '9910000000114' }) | Select-Object -First 1
Assert-MorrowSuccess (Invoke-MorrowApi DELETE '/mall4cloud_product/a/shop_cart/delete_item' ([long[]]@([long]$otherShopCartItem.cartItemId)) $token) 'remove second-shop cart item after quote' | Out-Null

Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/check_items' @(@{ shopCartItemId = $cartItemId; isChecked = 0 }) $token) 'API-10' | Out-Null
$checkedCart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08 after check'
$checkedItem = @(Get-CartItems $checkedCart | Where-Object { [string]$_.skuId -eq $demoSku }) | Select-Object -First 1
if ([int]$checkedItem.isChecked -ne 0) { throw 'API-10 selection change did not persist.' }
Assert-MorrowSuccess (Invoke-MorrowApi DELETE '/mall4cloud_product/a/shop_cart/delete_item' ([long[]]@($cartItemId)) $token) 'API-11' | Out-Null
Write-Output 'PASS API-08 to API-11: cart read, add, signed quantity delta, inventory guard, checked-state write, and deletion verified.'

# Use the synthetic merchant's existing upstream status action to prove MySQL binlog -> Canal -> RocketMQ -> search -> ES.
$sellerLogin = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = 'morrow_demo_shop'; credentials = $env:MORROW_DEMO_PASSWORD; sysType = 1 } '') 'seller login'
$sellerToken = [string]$sellerLogin.accessToken
$null = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_product/a/shop_cart/change_item' @{ spuId = [long]$demoSpu; skuId = [long]$demoSku; count = 1 } $token) 'add cart item before off-shelf test'
$staleCart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'cart before off-shelf test'
$staleCartItem = @(Get-CartItems $staleCart | Where-Object { [string]$_.skuId -eq $demoSku }) | Select-Object -First 1
if (-not $staleCartItem) { throw 'The consumer cart item was not available for the stale-item check.' }
$staleCartItemId = [long]$staleCartItem.cartItemId
$offShelf = Assert-MorrowSuccess (Invoke-MorrowApi PUT '/mall4cloud_product/admin/spu/prod_status' @{ spuId = [long]$demoSpu; status = 0 } $sellerToken) 'seller off-shelf action'
$offShelf | Out-Null
$afterOffShelf = $null
try {
    $offShelfDetail = Assert-MorrowSuccess (Invoke-MorrowApi GET "/mall4cloud_product/ua/spu/prod_info?spuId=$demoSpu" $null '') 'API-05 off-shelf detail'
    if ([string]$offShelfDetail.saleStatus -ne 'OFF_SHELF' -or [string]::IsNullOrWhiteSpace([string]$offShelfDetail.unavailableReason)) {
        throw 'Off-shelf product details did not include the current sale status and a readable unavailable reason.'
    }
    $staleCart = Assert-MorrowSuccess (Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token) 'API-08 stale cart detail'
    $staleCartItem = @(Get-CartItems $staleCart | Where-Object { [string]$_.skuId -eq $demoSku }) | Select-Object -First 1
    if (-not $staleCartItem -or $staleCartItem.available -ne $false -or
        [long]$staleCartItem.skuPriceFee -ne 19900 -or [int]$staleCartItem.availableStock -ne 4 -or
        [string]::IsNullOrWhiteSpace([string]$staleCartItem.unavailableReason)) {
        throw 'An off-shelf cart row must remain visible with the current price, stock, and unavailable reason.'
    }
    $afterOffShelf = Wait-SearchTotal "categoryId=$tertiaryA" 0
} finally {
    try {
        Invoke-MorrowApi -Method PUT -Path '/mall4cloud_product/admin/spu/prod_status' -Body @{ spuId = [long]$demoSpu; status = 1 } -Token $sellerToken | Out-Null
    } finally {
        Invoke-MorrowApi -Method DELETE -Path '/mall4cloud_product/a/shop_cart/delete_item' -Body ([long[]]@($staleCartItemId)) -Token $token | Out-Null
    }
}
$restored = Wait-SearchTotal "categoryId=$tertiaryA" 1
if (@($restored.list[0].spus | Where-Object { [string]$_.spuId -eq $demoSpu }).Count -ne 1) { throw 'Re-enabled seller product did not return to the consumer search index.' }
Write-Output 'PASS availability and sync path: product detail and a stale cart row show status/reason/current price/stock; Canal/RocketMQ updates ES on off-shelf and re-enable.'

$logout = Invoke-MorrowApi -Method POST -Path '/mall4cloud_auth/login_out' -Body $null -Token $token
Assert-MorrowSuccess $logout 'API-07' | Out-Null
Assert-MorrowRejected { Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $token } 'API-07 session reuse after logout' | Out-Null
Write-Output 'PASS API-07: logout invalidated the access token; the next protected request was rejected.'

# Account disable must revoke existing consumer sessions as well as block a new login.
$disableLogin = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = $env:MORROW_DEMO_PHONE; credentials = $env:MORROW_DEMO_PASSWORD; sysType = 0 } '') 'consumer login before disable test'
$disableToken = [string]$disableLogin.accessToken
$restoreDemoAccount = $true
try {
    Set-MorrowDemoAccountStatus -Status 0 -Token $disableToken
    Assert-MorrowRejected { Invoke-MorrowApi GET '/mall4cloud_product/a/shop_cart/info' $null $disableToken } 'consumer token after account disable' | Out-Null
    Assert-MorrowRejected { Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = $env:MORROW_DEMO_PHONE; credentials = $env:MORROW_DEMO_PASSWORD; sysType = 0 } '' } 'disabled consumer phone login' | Out-Null
} finally {
    if ($restoreDemoAccount) {
        $restoreSql = "UPDATE mall4cloud_auth.auth_account SET status = 1 WHERE user_id = $([long]$env:MORROW_DEMO_USER_ID) AND sys_type = 0 AND username = '$($env:MORROW_DEMO_PHONE)';"
        Invoke-MorrowCompose -ComposeArgs @(
            'exec', '-T', 'mysql', 'sh', '-c',
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -e "$1"',
            'sh', $restoreSql
        ) | Out-Null
        $restoredStatus = Invoke-MorrowCompose -ComposeArgs @(
            'exec', '-T', 'mysql', 'sh', '-c',
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -N -uroot -e "$1"',
            'sh', "SELECT COUNT(*) FROM mall4cloud_auth.auth_account WHERE user_id = $([long]$env:MORROW_DEMO_USER_ID) AND sys_type = 0 AND username = '$($env:MORROW_DEMO_PHONE)' AND status = 1;"
        )
        if ([long](@($restoredStatus)[-1]) -ne 1) { throw 'Could not restore the synthetic consumer account to enabled status.' }
    }
}
$restoredLogin = Assert-MorrowSuccess (Invoke-MorrowApi POST '/mall4cloud_auth/ua/login' @{ principal = $env:MORROW_DEMO_PHONE; credentials = $env:MORROW_DEMO_PASSWORD; sysType = 0 } '') 'consumer login after disable test cleanup'
if (-not $restoredLogin.accessToken) { throw 'The synthetic consumer could not log in after its account was restored.' }
Write-Output 'PASS auth disable: disabling the synthetic consumer revoked its existing token and rejected phone login; account status was restored.'
