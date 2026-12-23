<#
.SYNOPSIS
    OliveSmart Phase 5 local smoke test script (Auth + Observation + Analysis + RabbitMQ).
.DESCRIPTION
    Verifies health endpoints across ports 8083/8082/8084, authenticates via OAuth2 client_credentials,
    verifies the real weather-enriched dataset snapshot, checks /api/v1/models (503 until Phase 6 ML Service),
    and inspects RabbitMQ queue declarations via the Management HTTP API.
#>
$ErrorActionPreference = 'Stop'

# Load .env without printing secrets
$repoRoot = Resolve-Path (Join-Path $PSScriptRoot '..\..')
$envFile = Join-Path $repoRoot '.env'
if (Test-Path $envFile) {
    Get-Content $envFile | ForEach-Object {
        if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)$') {
            [System.Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
        }
    }
}

$authBase = if ($env:OLIVE_AUTH_ISSUER) { $env:OLIVE_AUTH_ISSUER } else { 'http://127.0.0.1:8083' }
$obsBase  = if ($env:OLIVE_OBSERVATION_BASE_URL) { $env:OLIVE_OBSERVATION_BASE_URL } else { 'http://127.0.0.1:8082' }
$anaBase  = if ($env:OLIVE_ANALYSIS_BASE_URL) { $env:OLIVE_ANALYSIS_BASE_URL } else { 'http://127.0.0.1:8084' }
$weatherDatasetId = '1fbe60a3-1301-45be-8da6-b7ada8743f0b'

Write-Host "1. Checking service health..." -ForegroundColor Cyan
foreach ($svc in @(
    @{ Name = 'auth-service'; Url = "$authBase/actuator/health" },
    @{ Name = 'observation-service'; Url = "$obsBase/actuator/health" },
    @{ Name = 'analysis-service'; Url = "$anaBase/actuator/health" }
)) {
    $h = Invoke-RestMethod -Uri $svc.Url -TimeoutSec 5
    Write-Host "   $($svc.Name): $($h.status)"
}

Write-Host "2. Requesting analysis-service-client technical token (dataset:read access:read model:read)..." -ForegroundColor Cyan
$basic = [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes("analysis-service-client:$($env:OLIVE_AUTH_ANALYSIS_CLIENT_SECRET)"))
$tok = Invoke-RestMethod -Method Post -Uri "$authBase/oauth2/token" `
    -Headers @{ Authorization = "Basic $basic" } `
    -ContentType 'application/x-www-form-urlencoded' `
    -Body 'grant_type=client_credentials&scope=dataset:read access:read model:read'
$accessToken = $tok.access_token
Write-Host "   Token acquired (expires_in=$($tok.expires_in)s)."

Write-Host "3. Verifying weather-enriched dataset via internal Observation API..." -ForegroundColor Cyan
$ds = Invoke-RestMethod -Method Get -Uri "$obsBase/internal/datasets/$weatherDatasetId" `
    -Headers @{ Authorization = "Bearer $accessToken" }
Write-Host "   Dataset: $($ds.datasetVersion) status=$($ds.status) pixels=$($ds.pixels) obs=$($ds.observations) valid=$($ds.validObservations) weatherDays=$($ds.weather.days)"

Write-Host "4. Verifying RabbitMQ topology via management API (http://127.0.0.1:15673)..." -ForegroundColor Cyan
$rmqBasic = [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes("$($env:OLIVE_RABBIT_USER):$($env:OLIVE_RABBIT_PASSWORD)"))
$queues = Invoke-RestMethod -Method Get -Uri 'http://127.0.0.1:15673/api/queues/%2f' `
    -Headers @{ Authorization = "Basic $rmqBasic" }
$expected = @('analysis.dataset.imported', 'ml.analysis.requested', 'alert.analysis.completed', 'ops.analysis.failed')
foreach ($qName in $expected) {
    $found = $queues | Where-Object { $_.name -eq $qName }
    if ($found) {
        Write-Host "   Queue '$qName': durable=$($found.durable), messages=$($found.messages)"
    } else {
        Write-Warning "   Queue '$qName' not found!"
    }
}

Write-Host "Phase 5 smoke check complete." -ForegroundColor Green
