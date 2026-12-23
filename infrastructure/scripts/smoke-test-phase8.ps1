<#
.SYNOPSIS
    OliveSmart Phase 8 End-to-End Spring Cloud Smoke Test (Config + Eureka + Gateway + All 5 Business Services).
.DESCRIPTION
    Verifies Config Server, Eureka registrations, API Gateway health & protected Prometheus metrics,
    OIDC discovery through http://localhost:8080, CORS preflight, internal route blocking (403),
    and—when -UserAccessToken is provided—all real V5 endpoints through http://localhost:8080 without
    modifying any real alert statuses.
#>
[CmdletBinding()]
param(
    [string]$GatewayBaseUrl = 'http://localhost:8080',
    [string]$ConfigBaseUrl = 'http://127.0.0.1:8888',
    [string]$EurekaBaseUrl = 'http://127.0.0.1:8761',
    [string]$AreaId = '00000000-0000-4000-8000-000000000001',
    [string]$RunId = '15fd37c0-49e2-4ad6-bfd2-62b9e02287c0',
    [string]$UserAccessToken = ''
)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$envPath = Join-Path $repoRoot '.env'
if (Test-Path $envPath) {
    Get-Content $envPath | ForEach-Object {
        if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)$') {
            if ([string]::IsNullOrEmpty([Environment]::GetEnvironmentVariable($Matches[1].Trim(), 'Process'))) {
                [Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
            }
        }
    }
}

function Basic-Header($u, $p) {
    'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("$u`:$p"))
}

function Invoke-Http($url, $method = 'GET', $headers = @{}) {
    try {
        $r = Invoke-WebRequest -Uri $url -Method $method -Headers $headers -UseBasicParsing
        return @{ Status = [int]$r.StatusCode; Body = $r.Content; Headers = $r.Headers }
    } catch {
        $resp = $_.Exception.Response
        if ($null -eq $resp) { throw }
        $sr = New-Object System.IO.StreamReader($resp.GetResponseStream())
        $body = $sr.ReadToEnd(); $sr.Dispose()
        return @{ Status = [int]$resp.StatusCode; Body = $body; Headers = $resp.Headers }
    }
}

Write-Host '1. Checking Config Server (8888), Eureka (8761), and API Gateway (8080) health...' -ForegroundColor Cyan
foreach ($svc in @(
    @{ Name = 'config-server'; Url = "$ConfigBaseUrl/actuator/health" },
    @{ Name = 'discovery-server'; Url = "$EurekaBaseUrl/actuator/health" },
    @{ Name = 'api-gateway'; Url = "$GatewayBaseUrl/actuator/health" }
)) {
    $h = Invoke-RestMethod -Uri $svc.Url -TimeoutSec 5
    Write-Host "   $($svc.Name): $($h.status)"
}

Write-Host '2. Checking Config Server authenticated Git resolution & cross-service isolation...' -ForegroundColor Cyan
$cfgUnauth = Invoke-Http "$ConfigBaseUrl/alert-service/local/main"
if ($cfgUnauth.Status -ne 401) { throw "Expected 401 on unauth Config Server, got $($cfgUnauth.Status)" }
$cfgAlert = Invoke-Http "$ConfigBaseUrl/alert-service/local/main" 'GET' @{ Authorization = (Basic-Header 'alert-service' $env:OLIVE_CONFIG_ALERT_PASSWORD) }
if ($cfgAlert.Status -ne 200) { throw "Expected 200 for alert-service config, got $($cfgAlert.Status)" }
$cfgJson = $cfgAlert.Body | ConvertFrom-Json
Write-Host "   alert-service/local/main resolved (Git version=$($cfgJson.version.Substring(0,8)))"
$cfgCross = Invoke-Http "$ConfigBaseUrl/auth-service/local/main" 'GET' @{ Authorization = (Basic-Header 'alert-service' $env:OLIVE_CONFIG_ALERT_PASSWORD) }
if ($cfgCross.Status -ne 403) { throw "Expected 403 cross-service config, got $($cfgCross.Status)" }

Write-Host '3. Checking Eureka registrations...' -ForegroundColor Cyan
$eurApps = Invoke-RestMethod -Uri "$EurekaBaseUrl/eureka/apps" -Headers @{
    Authorization = (Basic-Header $env:OLIVE_EUREKA_USER $env:OLIVE_EUREKA_PASSWORD)
    Accept = 'application/json'
}
$registered = @($eurApps.applications.application | ForEach-Object { $_.name })
Write-Host "   Registered apps: $($registered -join ', ')"

Write-Host '4. Checking OIDC discovery, CORS preflight, Prometheus auth, and internal blocking via Gateway...' -ForegroundColor Cyan
$oidc = Invoke-RestMethod -Uri "$GatewayBaseUrl/.well-known/openid-configuration"
Write-Host "   OIDC issuer=$($oidc.issuer) authorize=$($oidc.authorization_endpoint)"
$promUnauth = Invoke-Http "$GatewayBaseUrl/actuator/prometheus"
if ($promUnauth.Status -ne 401) { throw "Expected 401 on unauth /actuator/prometheus, got $($promUnauth.Status)" }
$promOk = Invoke-Http "$GatewayBaseUrl/actuator/prometheus" 'GET' @{ Authorization = (Basic-Header $env:OLIVE_METRICS_USER $env:OLIVE_METRICS_PASSWORD) }
if ($promOk.Status -ne 200) { throw "Expected 200 on auth /actuator/prometheus, got $($promOk.Status)" }

$cors = Invoke-Http "$GatewayBaseUrl/api/v1/alerts" 'OPTIONS' @{
    Origin = 'http://localhost:5173'
    'Access-Control-Request-Method' = 'GET'
    'Access-Control-Request-Headers' = 'Authorization,Content-Type,Idempotency-Key'
}
if ($cors.Status -ne 200) { throw "Expected 200 CORS preflight, got $($cors.Status)" }
Write-Host "   CORS preflight OK (Allow-Origin=$($cors.Headers['Access-Control-Allow-Origin']))"

$intBlock = Invoke-Http "$GatewayBaseUrl/internal/access"
if ($intBlock.Status -ne 403) { throw "Expected 403 on /internal/access, got $($intBlock.Status)" }
Write-Host '   /internal/access blocked with 403 OK'

if (-not [string]::IsNullOrWhiteSpace($UserAccessToken)) {
    Write-Host '5. Verifying real V5 endpoints through Gateway http://localhost:8080...' -ForegroundColor Cyan
    $hdr = @{ Authorization = "Bearer $UserAccessToken" }
    foreach ($ep in @(
        '/api/v1/me',
        '/api/v1/areas',
        '/api/v1/datasets',
        '/api/v1/models',
        "/api/v1/analyses/$RunId/metrics",
        "/api/v1/analyses/$RunId/map?year=2024&week=16&limit=20",
        "/api/v1/alerts?areaId=$AreaId&from=2024-04-15&to=2024-04-15&limit=20"
    )) {
        $r = Invoke-Http "$GatewayBaseUrl$ep" 'GET' $hdr
        if ($r.Status -ne 200) { throw "Gateway call $ep failed with $($r.Status): $($r.Body)" }
        Write-Host "   GET $ep -> 200 OK"
    }
    $exp = Invoke-Http "$GatewayBaseUrl/api/v1/alerts/export?areaId=$AreaId&from=2024-04-15&to=2024-04-15" 'GET' $hdr
    if ($exp.Status -ne 200) { throw "Export failed with $($exp.Status)" }
    $lines = ($exp.Body.Trim() -split "`r?`n").Count
    Write-Host "   GET /api/v1/alerts/export (Week 16) -> 200 OK ($lines lines = 1 header + $($lines - 1) rows)"
} else {
    Write-Host '5. Skipping protected V5 calls (pass -UserAccessToken <jwt> to query all /api/v1/** routes).' -ForegroundColor Yellow
}

Write-Host 'Phase 8 smoke check complete.' -ForegroundColor Green
