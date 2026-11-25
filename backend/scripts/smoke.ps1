param(
    [string] $BaseUrl,
    [string] $PrometheusUrl,
    [string] $GrafanaUrl,
    [switch] $CheckMonitoring
)

$ErrorActionPreference = 'Stop'
$settings = @{}
$projectRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Get-Content -LiteralPath (Join-Path $projectRoot '.env') |
    ForEach-Object {
        if ($_ -match '^([A-Z_]+)=(.*)$') {
            $settings[$Matches[1]] = $Matches[2]
        }
    }

if (-not $BaseUrl) {
    $apiPort = if ($env:API_PORT) { $env:API_PORT } elseif ($settings.API_PORT) { $settings.API_PORT } else { '8080' }
    $BaseUrl = "http://127.0.0.1:$apiPort"
}
if (-not $PrometheusUrl) {
    $metricsPort = if ($env:PROMETHEUS_PORT) { $env:PROMETHEUS_PORT } elseif ($settings.PROMETHEUS_PORT) { $settings.PROMETHEUS_PORT } else { '9090' }
    $PrometheusUrl = "http://127.0.0.1:$metricsPort"
}
$adminEmail = if ($env:ADMIN_EMAIL) { $env:ADMIN_EMAIL } else { $settings.ADMIN_EMAIL }
$adminPassword = if ($env:ADMIN_PASSWORD) { $env:ADMIN_PASSWORD } else { $settings.ADMIN_PASSWORD }

function Assert-That([bool] $Condition, [string] $Message) {
    if (-not $Condition) { throw $Message }
}

function Invoke-Api {
    param(
        [string] $Method,
        [string] $Path,
        [object] $Body,
        [string] $Token,
        [int] $Status = 200,
        [hashtable] $Headers = @{}
    )
    if ($Token) { $Headers.Authorization = "Bearer $Token" }
    $request = @{ Method = $Method; Uri = "$BaseUrl$Path"; Headers = $Headers; UseBasicParsing = $true; TimeoutSec = 12 }
    if ($null -ne $Body) {
        $request.ContentType = 'application/json'
        $request.Body = $Body | ConvertTo-Json -Depth 8 -Compress
    }
    try {
        $response = Invoke-WebRequest @request
    } catch {
        if ($_.Exception.Response -and [int] $_.Exception.Response.StatusCode -eq $Status) { return }
        throw
    }
    Assert-That ([int] $response.StatusCode -eq $Status) "$Method $Path returned $($response.StatusCode), expected $Status."
    if ($response.Content) { $response.Content | ConvertFrom-Json }
}

function Wait-For {
    param([string] $Description, [scriptblock] $Check)
    $deadline = [DateTime]::UtcNow.AddSeconds(45)
    do {
        $result = & $Check
        if ($result) { return $result }
        Start-Sleep -Milliseconds 500
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Timed out waiting for $Description."
}

function Wait-Order([string] $OrderId, [string] $State) {
    Wait-For "$OrderId to reach $State" {
        $current = Invoke-Api GET "/api/orders/$OrderId" -Token $customer
        if ($current.status -eq $State) { $current }
    }
}

function Place-Order([int] $Quantity, [string] $Key) {
    Invoke-Api POST '/api/orders' @{ items = @(@{ productId = $product.id; quantity = $Quantity }) } -Token $customer -Status 202 -Headers @{ 'Idempotency-Key' = $Key }
}

function Get-Stock {
    (Invoke-Api GET "/api/products/$($product.id)/stock").available
}

function New-Customer([string] $Email) {
    $identity = @{ email = $Email; password = [guid]::NewGuid().ToString() }
    $null = Invoke-Api POST '/api/auth/register' ($identity + @{ name = 'Smoke Customer' }) -Status 201
    (Invoke-Api POST '/api/auth/login' $identity).accessToken
}

$run = [guid]::NewGuid().ToString('N')
$customerEmail = "smoke-$run@example.test"
$customer = New-Customer $customerEmail
$otherCustomer = New-Customer "other-$run@example.test"
$admin = (Invoke-Api POST '/api/auth/login' @{ email = $adminEmail; password = $adminPassword }).accessToken

$null = Invoke-Api GET '/api/users/me' -Status 401
$userProfile = Invoke-Api GET '/api/users/me' -Token $customer
Assert-That ($userProfile.email -eq $customerEmail -and $userProfile.role -eq 'CUSTOMER') 'JWT profile does not match.'
$null = Invoke-Api GET '/api/products?page=-1' -Status 400

$draft = @{ sku = "SMOKE-$($run.ToUpperInvariant())"; name = 'Smoke product'; description = 'Demo product'; unitPriceCents = 1250; initialStock = 5 }
$null = Invoke-Api POST '/api/products' $draft -Token $customer -Status 403
$product = Invoke-Api POST '/api/products' $draft -Token $admin -Status 201
$null = Invoke-Api POST '/api/products' $draft -Token $admin -Status 409
$null = Invoke-Api GET '/api/products?size=10'
$firstRead = Invoke-Api GET "/api/products/$($product.id)"
$cachedRead = Invoke-Api GET "/api/products/$($product.id)"
Assert-That ($firstRead.name -eq $cachedRead.name) 'Product reads differed.'
$null = Invoke-Api PUT "/api/products/$($product.id)" @{ name = 'Updated smoke product'; description = 'Updated'; unitPriceCents = 1500; active = $true } -Token $admin
$updated = Invoke-Api GET "/api/products/$($product.id)"
Assert-That ($updated.name -eq 'Updated smoke product' -and $updated.unitPriceCents -eq 1500) 'Catalog cache was not invalidated.'
$null = Invoke-Api GET "/api/products/$($product.id)"
$added = Invoke-Api POST "/api/products/$($product.id)/stock" @{ quantity = 1 } -Token $admin
Assert-That ($added.available -eq 6) 'Stock addition failed.'
Write-Host 'Passed JWT, ownership setup, admin roles, validation, catalog, and Redis cache invalidation.'

$key = [guid]::NewGuid().ToString()
$placed = Place-Order 2 $key
$replayed = Place-Order 2 $key
Assert-That ($replayed.id -eq $placed.id -and $placed.totalCents -eq 3000) 'Order replay or price calculation failed.'
$null = Invoke-Api POST '/api/orders' @{ items = @(@{ productId = $product.id; quantity = 3 }) } -Token $customer -Status 409 -Headers @{ 'Idempotency-Key' = $key }
$null = Invoke-Api GET "/api/orders/$($placed.id)" -Token $otherCustomer -Status 404
$null = Invoke-Api POST '/api/payments' @{ orderId = $placed.id; simulation = 'APPROVE' } -Token $otherCustomer -Status 404
$null = Wait-Order $placed.id 'AWAITING_PAYMENT'
Assert-That ((Get-Stock) -eq 4) 'Stock was reserved more than once.'
$payment = Invoke-Api POST '/api/payments' @{ orderId = $placed.id; simulation = 'APPROVE' } -Token $customer -Status 202
$paymentReplay = Invoke-Api POST '/api/payments' @{ orderId = $placed.id; simulation = 'DECLINE' } -Token $customer -Status 202
$paymentRead = Invoke-Api GET "/api/payments/$($placed.id)" -Token $customer
Assert-That ($payment.status -eq 'SUCCEEDED' -and $payment.amountCents -eq 3000 -and $paymentReplay.createdAt -eq $paymentRead.createdAt -and $paymentReplay.status -eq 'SUCCEEDED') 'Payment replay did not return the original attempt.'
$null = Wait-Order $placed.id 'CONFIRMED'
Write-Host 'Passed approved payment, order ownership, and order/payment idempotency.'

$declined = Place-Order 1 ([guid]::NewGuid().ToString())
$null = Wait-Order $declined.id 'AWAITING_PAYMENT'
Assert-That ((Get-Stock) -eq 3) 'Declined order did not reserve stock.'
$null = Invoke-Api POST '/api/payments' @{ orderId = $declined.id; simulation = 'DECLINE' } -Token $customer -Status 202
$cancelled = Wait-Order $declined.id 'CANCELLED'
Assert-That ($cancelled.reason -eq 'PAYMENT_DECLINED') 'Decline reason was not recorded.'
$null = Wait-For 'stock release' { (Get-Stock) -eq 4 }

$shortage = Place-Order 5 ([guid]::NewGuid().ToString())
$cancelled = Wait-Order $shortage.id 'CANCELLED'
Assert-That ($cancelled.reason -eq 'INSUFFICIENT_STOCK' -and (Get-Stock) -eq 4) 'Stock rejection was inconsistent.'
$null = Invoke-Api POST '/api/payments' @{ orderId = $shortage.id; simulation = 'APPROVE' } -Token $customer -Status 409
$orders = Invoke-Api GET '/api/orders?page=0&size=2' -Token $customer
Assert-That ($orders.content.Count -eq 2 -and $orders.totalElements -eq 3) 'Order pagination is incorrect.'
Write-Host 'Passed declined payment, stock compensation, insufficient stock, and pagination.'

$inbox = Wait-For 'three terminal notifications' {
    $page = Invoke-Api GET '/api/notifications' -Token $customer
    if ($page.totalElements -ge 3) { $page }
}
Assert-That ($inbox.totalElements -eq 3) 'Expected exactly one terminal notification per order.'
$notification = $inbox.content | Where-Object { $_.orderId -eq $placed.id }
Assert-That ($notification.type -eq 'ORDER_CONFIRMED') 'Confirmation notification missing.'
$null = Invoke-Api GET "/api/notifications/$($notification.id)" -Token $otherCustomer -Status 404
$null = Invoke-Api GET "/api/notifications/$($notification.id)" -Token $customer
$read = Invoke-Api PATCH "/api/notifications/$($notification.id)/read" -Token $customer
Assert-That ([bool] $read.readAt) 'Notification was not marked read.'
Write-Host 'Passed asynchronous notification delivery and read state.'

if ($CheckMonitoring) {
    $null = Wait-For 'all nine Prometheus scrape targets' {
        $targets = (Invoke-RestMethod "$PrometheusUrl/api/v1/targets").data.activeTargets
        $targets.Count -eq 9 -and @($targets | Where-Object { $_.health -ne 'up' }).Count -eq 0
    }
    $null = Wait-For 'a Redis cache hit and a published order event in Prometheus' {
        $cache = [uri]::EscapeDataString('cache_gets_total{cache="catalogProducts",result="hit"} > 0')
        $events = [uri]::EscapeDataString('workflow_events_published_total{event_type="ORDER_CONFIRMED"} > 0')
        $cacheResult = (Invoke-RestMethod "$PrometheusUrl/api/v1/query?query=$cache").data.result
        $eventResult = (Invoke-RestMethod "$PrometheusUrl/api/v1/query?query=$events").data.result
        $cacheResult.Count -gt 0 -and $eventResult.Count -gt 0
    }
    if (-not $GrafanaUrl) {
        $dashboardPort = if ($env:GRAFANA_PORT) { $env:GRAFANA_PORT } elseif ($settings.GRAFANA_PORT) { $settings.GRAFANA_PORT } else { '3001' }
        $GrafanaUrl = "http://127.0.0.1:$dashboardPort"
    }
    $grafanaPassword = if ($env:GRAFANA_PASSWORD) { $env:GRAFANA_PASSWORD } else { $settings.GRAFANA_PASSWORD }
    $credentials = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("admin:$grafanaPassword"))
    $dashboard = Invoke-RestMethod "$GrafanaUrl/api/dashboards/uid/order-platform" -Headers @{ Authorization = "Basic $credentials" }
    Assert-That ($dashboard.dashboard.panels.Count -ge 10) 'Grafana dashboard was not provisioned.'
    $lagPanel = $dashboard.dashboard.panels | Where-Object { $_.title -like 'Kafka consumer lag*' }
    $lagQuery = [uri]::EscapeDataString($lagPanel.targets[0].expr)
    $null = Wait-For 'Kafka lag metrics for the three consumers' {
        (Invoke-RestMethod "$PrometheusUrl/api/v1/query?query=$lagQuery").data.result.Count -eq 3
    }
    Write-Host 'Passed Prometheus target and metric checks and Grafana dashboard provisioning.'
}

$null = Invoke-Api PUT "/api/products/$($product.id)" @{ name = 'Updated smoke product'; description = 'Updated'; unitPriceCents = 1500; active = $false } -Token $admin
Write-Host "Integration checks passed. Confirmed order: $($placed.id)"
