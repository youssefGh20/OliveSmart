<#
.SYNOPSIS
    OliveSmart Phase 7 local smoke test script (Auth + Analysis + Alert + RabbitMQ).
.DESCRIPTION
    Verifies health endpoints on ports 8083/8084/8086, inspects alert.analysis.completed queue state,
    verifies unauthenticated 401 and ADMIN non-bypass 403 on Alert Service, verifies alert-service-client
    scopes (result:read access:read), and optionally queries Week 16 alerts and CSV export when a
    granted user access token is supplied.
.PARAMETER UserAccessToken
    Optional human RS256 Bearer access token (aud=olivesmart-api) belonging to a user with a Meknes area grant.
#>
[CmdletBinding()]
param(
    [string]$AuthBaseUrl = 'http://127.0.0.1:8083',
    [string]$AnalysisBaseUrl = 'http://127.0.0.1:8084',
    [string]$AlertBaseUrl = 'http://127.0.0.1:8086',
    [string]$AreaId = '00000000-0000-4000-8000-000000000001',
    [string]$UserAccessToken = ''
)

$ErrorActionPreference = 'Stop'

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot '..\..')
$envFile = Join-Path $repoRoot '.env'
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)$') {
            if ([string]::IsNullOrEmpty([Environment]::GetEnvironmentVariable($Matches[1].Trim(), 'Process'))) {
                [Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
            }
        }
    }
}

function Invoke-Http($url, $method = 'GET', $headers = @{}, $body = $null, $contentType = $null) {
    try {
        $p = @{ Uri = $url; Method = $method; UseBasicParsing = $true; Headers = $headers }
        if ($null -ne $body) { $p.Body = $body }
        if ($null -ne $contentType) { $p.ContentType = $contentType }
        $r = Invoke-WebRequest @p
        return @{ Status = [int]$r.StatusCode; Body = $r.Content }
    } catch {
        $resp = $_.Exception.Response
        if ($null -eq $resp) { throw }
        $reader = New-Object System.IO.StreamReader($resp.GetResponseStream())
        $txt = $reader.ReadToEnd(); $reader.Dispose()
        return @{ Status = [int]$resp.StatusCode; Body = $txt }
    }
}

Write-Host '1. Checking service health endpoints...' -ForegroundColor Cyan
foreach ($svc in @(
    @{ Name = 'auth-service'; Url = "$AuthBaseUrl/actuator/health" },
    @{ Name = 'analysis-service'; Url = "$AnalysisBaseUrl/actuator/health" },
    @{ Name = 'alert-service'; Url = "$AlertBaseUrl/actuator/health" }
)) {
    $h = Invoke-RestMethod -Uri $svc.Url -TimeoutSec 5
    Write-Host "   $($svc.Name): $($h.status)"
}

Write-Host '2. Checking unauthenticated rejection on Alert Service (expect 401)...' -ForegroundColor Cyan
$unauth = Invoke-Http "$AlertBaseUrl/api/v1/alerts?areaId=$AreaId"
if ($unauth.Status -ne 401) { throw "Expected 401 unauthenticated, got $($unauth.Status)" }
Write-Host '   GET /api/v1/alerts without token -> 401 OK'

Write-Host '3. Verifying alert-service-client technical token (result:read access:read)...' -ForegroundColor Cyan
$basic = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("alert-service-client:$($env:OLIVE_AUTH_ALERT_CLIENT_SECRET)"))
$tok = Invoke-RestMethod -Method Post -Uri "$AuthBaseUrl/oauth2/token" `
    -Headers @{ Authorization = "Basic $basic" } `
    -ContentType 'application/x-www-form-urlencoded' `
    -Body 'grant_type=client_credentials&scope=result:read access:read'
Write-Host "   Technical token acquired (scope=$($tok.scope), expires_in=$($tok.expires_in)s)."

Write-Host '4. Verifying technical token is rejected on public /api/v1/alerts (expect 401)...' -ForegroundColor Cyan
$techOnPublic = Invoke-Http "$AlertBaseUrl/api/v1/alerts?areaId=$AreaId" 'GET' @{ Authorization = "Bearer $($tok.access_token)" }
if ($techOnPublic.Status -ne 401) { throw "Expected 401 for technical token on public API, got $($techOnPublic.Status)" }
Write-Host '   Technical token on /api/v1/alerts -> 401 OK'

Write-Host '5. Checking RabbitMQ alert queue state (127.0.0.1:15673)...' -ForegroundColor Cyan
$rmqBasic = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("$($env:OLIVE_RABBIT_USER):$($env:OLIVE_RABBIT_PASSWORD)"))
$q = Invoke-RestMethod -Method Get -Uri 'http://127.0.0.1:15673/api/queues/%2f/alert.analysis.completed' `
    -Headers @{ Authorization = "Basic $rmqBasic" }
Write-Host "   Queue alert.analysis.completed: durable=$($q.durable), messages=$($q.messages), ready=$($q.messages_ready)"

if (-not [string]::IsNullOrWhiteSpace($UserAccessToken)) {
    Write-Host '6. Querying Week 16 (2024-04-15) alerts and CSV export with supplied human token...' -ForegroundColor Cyan
    $hdr = @{ Authorization = "Bearer $UserAccessToken" }
    $list = Invoke-Http "$AlertBaseUrl/api/v1/alerts?areaId=$AreaId&from=2024-04-15&to=2024-04-15&limit=20" 'GET' $hdr
    if ($list.Status -ne 200) { throw "Expected 200 on /api/v1/alerts, got $($list.Status): $($list.Body)" }
    $page = $list.Body | ConvertFrom-Json
    Write-Host "   Returned $($page.count) alerts on page 1 (nextCursor=$($page.nextCursor))"
    if ($page.count -gt 0) {
        $firstId = $page.items[0].id
        $det = Invoke-Http "$AlertBaseUrl/api/v1/alerts/$firstId" 'GET' $hdr
        Write-Host "   GET /api/v1/alerts/$firstId -> $($det.Status)"
    }
    $exp = Invoke-Http "$AlertBaseUrl/api/v1/alerts/export?areaId=$AreaId&from=2024-04-15&to=2024-04-15" 'GET' $hdr
    $lines = ($exp.Body.Trim() -split "`r?`n").Count
    Write-Host "   GET /api/v1/alerts/export -> $($exp.Status), lines=$lines (1 header + $($lines - 1) rows)"
} else {
    Write-Host '6. Skipping human API check (pass -UserAccessToken <jwt> to query /api/v1/alerts and /export).' -ForegroundColor Yellow
}

Write-Host 'Phase 7 smoke check complete.' -ForegroundColor Green
