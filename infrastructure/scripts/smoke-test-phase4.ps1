<#
.SYNOPSIS
End-to-end Phase 4 smoke test verifying Auth Service (8083) + Observation Service (8082)
integration: JWT validation, study-area grants, ADMIN non-bypass, internal dataset/observation/weather APIs,
and database integrity.
#>
[CmdletBinding()]
param(
    [string]$AuthBaseUrl = 'http://127.0.0.1:8083',
    [string]$ObsBaseUrl = 'http://127.0.0.1:8082',
    [string]$DatasetId = '190dd400-30df-4b78-b1aa-125c51d32c95',
    [string]$MeknesAreaId = '00000000-0000-4000-8000-000000000001'
)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$envPath = Join-Path $repoRoot '.env'
if (Test-Path $envPath) {
    Get-Content $envPath | ForEach-Object {
        if ($_ -match '^([^#=]+)=(.*)$') {
            $k = $matches[1].Trim(); $v = $matches[2].Trim()
            if ([string]::IsNullOrEmpty([Environment]::GetEnvironmentVariable($k, 'Process'))) {
                [Environment]::SetEnvironmentVariable($k, $v, 'Process')
            }
        }
    }
}

function Assert-Eq($actual, $expected, $label) {
    if ($actual -ne $expected) { throw "SMOKE TEST FAILED [$label]: expected '$expected', got '$actual'" }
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

function Basic-Header($id, $secret) {
    return 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("$id`:$secret"))
}

function Login-And-Get-PkceToken($email, $password) {
    $session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $loginPage = Invoke-WebRequest -Uri "$AuthBaseUrl/login" -WebSession $session -UseBasicParsing
    if ($loginPage.Content -notmatch 'name="_csrf"\s+type="hidden"\s+value="([^"]+)"' -and
        $loginPage.Content -notmatch 'name="_csrf"\s+value="([^"]+)"') {
        throw 'Could not extract CSRF token from /login'
    }
    $csrf = $matches[1]
    try {
        $null = Invoke-WebRequest -Uri "$AuthBaseUrl/login" -Method Post -WebSession $session -UseBasicParsing -Body @{
            username = $email; password = $password; _csrf = $csrf
        }
    } catch {}

    $verifier = 'smoke-pkce-verifier-' + [Guid]::NewGuid().ToString('N') + '0123456789'
    $sha = [System.Security.Cryptography.SHA256]::Create()
    $challenge = [Convert]::ToBase64String($sha.ComputeHash([Text.Encoding]::ASCII.GetBytes($verifier))).TrimEnd('=').Replace('+', '-').Replace('/', '_')
    $sha.Dispose()

    $cb = "$AuthBaseUrl/dev/callback"
    $authUrl = "$AuthBaseUrl/oauth2/authorize?response_type=code&client_id=olivesmart-dev-public&redirect_uri=$([Uri]::EscapeDataString($cb))&scope=$([Uri]::EscapeDataString('openid profile email olivesmart.read olivesmart.write'))&state=smoke&code_challenge=$challenge&code_challenge_method=S256"
    $cbResp = (Invoke-WebRequest -Uri $authUrl -WebSession $session -UseBasicParsing).Content | ConvertFrom-Json
    if (-not $cbResp.received) { throw 'Did not receive PKCE auth code' }

    $tok = Invoke-Http "$AuthBaseUrl/oauth2/token" 'POST' @{} `
        "grant_type=authorization_code&client_id=olivesmart-dev-public&code=$([Uri]::EscapeDataString($cbResp.code))&redirect_uri=$([Uri]::EscapeDataString($cb))&code_verifier=$verifier" `
        'application/x-www-form-urlencoded'
    Assert-Eq $tok.Status 200 "PKCE token exchange for $email"
    return ($tok.Body | ConvertFrom-Json)
}

Write-Host '1. Checking unauthenticated 401 and minimal /actuator/health...'
Assert-Eq (Invoke-Http "$ObsBaseUrl/actuator/health").Status 200 'obs health'
Assert-Eq (Invoke-Http "$ObsBaseUrl/api/v1/datasets").Status 401 'unauth datasets 401'
Assert-Eq (Invoke-Http "$ObsBaseUrl/internal/datasets/$DatasetId").Status 401 'unauth internal dataset 401'

Write-Host '2. Authenticating as bootstrap ADMIN (PKCE) and verifying ID token rejection + ADMIN non-bypass...'
$adminTokens = Login-And-Get-PkceToken $env:OLIVE_AUTH_BOOTSTRAP_ADMIN_EMAIL $env:OLIVE_AUTH_BOOTSTRAP_ADMIN_PASSWORD
Assert-Eq (Invoke-Http "$ObsBaseUrl/api/v1/datasets" 'GET' @{ Authorization = "Bearer $($adminTokens.id_token)" }).Status 401 'ID token rejected on API'
Assert-Eq (Invoke-Http "$ObsBaseUrl/internal/datasets/$DatasetId" 'GET' @{ Authorization = "Bearer $($adminTokens.access_token)" }).Status 401 'human token rejected on internal API'
Assert-Eq (Invoke-Http "$ObsBaseUrl/api/v1/datasets/$DatasetId/stats" 'GET' @{ Authorization = "Bearer $($adminTokens.access_token)" }).Status 403 'ADMIN without grant denied 403'

Write-Host '3. Creating temporary AGRONOME, granting Meknes area, verifying protected reads...'
$tempEmail = "smoke-agro-$([Guid]::NewGuid().ToString('N').Substring(0,8))@olivesmart.local"
$tempPass = 'SmokeAgroPass#2026!'
$created = Invoke-Http "$AuthBaseUrl/api/v1/users" 'POST' @{ Authorization = "Bearer $($adminTokens.access_token)" } `
    ("{`"firstName`":`"Smoke`",`"lastName`":`"Agronome`",`"email`":`"$tempEmail`",`"password`":`"$tempPass`",`"roles`":[`"AGRONOME`"]}") `
    'application/json'
Assert-Eq $created.Status 201 'create temp agronome'
$agroId = ($created.Body | ConvertFrom-Json).id

try {
    $grant = Invoke-Http "$AuthBaseUrl/api/v1/users/$agroId/areas/$MeknesAreaId" 'PUT' @{ Authorization = "Bearer $($adminTokens.access_token)" }
    Assert-Eq $grant.Status 200 'grant Meknes area via live Observation Service check'

    $agroTokens = Login-And-Get-PkceToken $tempEmail $tempPass
    $stats = Invoke-Http "$ObsBaseUrl/api/v1/datasets/$DatasetId/stats" 'GET' @{ Authorization = "Bearer $($agroTokens.access_token)" }
    Assert-Eq $stats.Status 200 'granted agronome reads stats'
    $statsObj = $stats.Body | ConvertFrom-Json
    Assert-Eq $statsObj.pixels 11173 'stats pixels'
    Assert-Eq $statsObj.observations 2904979 'stats observations'
    Assert-Eq $statsObj.weatherDays 0 'stats weatherDays'

    $map = Invoke-Http "$ObsBaseUrl/api/v1/observations/map?datasetVersion=$DatasetId&year=2024&week=16&limit=10" 'GET' @{ Authorization = "Bearer $($agroTokens.access_token)" }
    Assert-Eq $map.Status 200 'granted agronome reads map'
    Assert-Eq (($map.Body | ConvertFrom-Json).count) 10 'map page count'

    Write-Host '4. Verifying analysis-service-client technical token (dataset:read) on internal data APIs...'
    $svcTok = Invoke-Http "$AuthBaseUrl/oauth2/token" 'POST' `
        @{ Authorization = (Basic-Header 'analysis-service-client' $env:OLIVE_AUTH_ANALYSIS_CLIENT_SECRET) } `
        'grant_type=client_credentials&scope=dataset:read' 'application/x-www-form-urlencoded'
    Assert-Eq $svcTok.Status 200 'analysis-service-client token'
    $dsToken = ($svcTok.Body | ConvertFrom-Json).access_token

    Assert-Eq (Invoke-Http "$ObsBaseUrl/api/v1/datasets" 'GET' @{ Authorization = "Bearer $dsToken" }).Status 401 'technical token rejected on human API'

    $meta = Invoke-Http "$ObsBaseUrl/internal/datasets/$DatasetId" 'GET' @{ Authorization = "Bearer $dsToken" }
    Assert-Eq $meta.Status 200 'internal dataset metadata'
    $metaObj = $meta.Body | ConvertFrom-Json
    Assert-Eq $metaObj.pixels 11173 'internal meta pixels'
    Assert-Eq $metaObj.observations 2904979 'internal meta obs'
    Assert-Eq $metaObj.weather.available $false 'internal meta weather unavailable'

    $p1 = Invoke-Http "$ObsBaseUrl/internal/datasets/$DatasetId/observations?fromYear=2020&toYear=2021&limit=5" 'GET' @{ Authorization = "Bearer $dsToken" }
    Assert-Eq $p1.Status 200 'internal obs page 1'
    $p1Obj = $p1.Body | ConvertFrom-Json
    Assert-Eq $p1Obj.count 5 'internal obs page 1 count'
    $c = $p1Obj.nextCursor
    $p2 = Invoke-Http "$ObsBaseUrl/internal/datasets/$DatasetId/observations?fromYear=2020&toYear=2021&limit=5&cursorPixelId=$($c.pixelId)&cursorYear=$($c.year)&cursorWeek=$($c.week)" 'GET' @{ Authorization = "Bearer $dsToken" }
    Assert-Eq $p2.Status 200 'internal obs page 2'
    $p2Obj = $p2.Body | ConvertFrom-Json
    Assert-Eq $p2Obj.count 5 'internal obs page 2 count'
    if ($p1Obj.items[4].pixelId -eq $p2Obj.items[0].pixelId -and $p1Obj.items[4].year -eq $p2Obj.items[0].year -and $p1Obj.items[4].week -eq $p2Obj.items[0].week) {
        throw 'Duplicate record across internal observation pages!'
    }

    $w = Invoke-Http "$ObsBaseUrl/internal/datasets/$DatasetId/weather" 'GET' @{ Authorization = "Bearer $dsToken" }
    Assert-Eq $w.Status 200 'internal weather'
    Assert-Eq (($w.Body | ConvertFrom-Json).count) 0 'internal weather count 0'

    Write-Host 'ALL PHASE 4 LIVE SMOKE CHECKS PASSED!'
} finally {
    docker exec olivesmart-postgres-1 psql -U olivesmart_auth -d auth_db -c "DELETE FROM olivesmart_auth.users WHERE id = '$agroId';" | Out-Null
}
