<#
.SYNOPSIS
    Stage 4 CI verifier for JaCoCo XML and HTML coverage reports across all 7 microservices.
.DESCRIPTION
    Verifies that target/jacoco.exec, target/site/jacoco/jacoco.xml, and
    target/site/jacoco/index.html exist and are non-empty for every microservice.
    Emits a per-service line and branch coverage summary and fails if any report is missing.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$reportDir = Join-Path $repoRoot 'ci-reports'
New-Item -ItemType Directory -Force -Path $reportDir | Out-Null

$services = @(
    'config-server',
    'discovery-server',
    'auth-service',
    'observation-service',
    'analysis-service',
    'alert-service',
    'api-gateway'
)

$missing = @()
$summaryLines = @()
$summaryLines += 'OliveSmart JaCoCo Coverage Summary'
$summaryLines += ('=' * 78)
$summaryLines += ('{0,-22} {1,-16} {2,-16} {3}' -f 'Service', 'Line Coverage', 'Branch Coverage', 'Report')
$summaryLines += ('-' * 78)

foreach ($svc in $services) {
    $execPath = Join-Path $repoRoot "backend\$svc\target\jacoco.exec"
    $xmlPath  = Join-Path $repoRoot "backend\$svc\target\site\jacoco\jacoco.xml"
    $htmlPath = Join-Path $repoRoot "backend\$svc\target\site\jacoco\index.html"

    if (-not (Test-Path $execPath) -or (Get-Item $execPath).Length -eq 0) {
        $missing += "$svc : missing or empty target\jacoco.exec"
    }
    if (-not (Test-Path $xmlPath) -or (Get-Item $xmlPath).Length -eq 0) {
        $missing += "$svc : missing or empty target\site\jacoco\jacoco.xml"
        continue
    }
    if (-not (Test-Path $htmlPath) -or (Get-Item $htmlPath).Length -eq 0) {
        $missing += "$svc : missing or empty target\site\jacoco\index.html"
    }

    try {
        [xml]$doc = Get-Content -Path $xmlPath -Raw -Encoding UTF8
    } catch {
        $missing += "$svc : invalid XML in $xmlPath ($($_.Exception.Message))"
        continue
    }

    $lineCounter = $doc.report.counter | Where-Object { $_.type -eq 'LINE' } | Select-Object -Last 1
    $branchCounter = $doc.report.counter | Where-Object { $_.type -eq 'BRANCH' } | Select-Object -Last 1

    $lineText = 'N/A'
    if ($lineCounter) {
        $cov = [int]$lineCounter.covered
        $mis = [int]$lineCounter.missed
        $tot = $cov + $mis
        $pct = if ($tot -gt 0) { 100.0 * $cov / $tot } else { 0.0 }
        $lineText = '{0:N1}% ({1}/{2})' -f $pct, $cov, $tot
    }

    $branchText = 'N/A'
    if ($branchCounter) {
        $bcov = [int]$branchCounter.covered
        $bmis = [int]$branchCounter.missed
        $btot = $bcov + $bmis
        $bpct = if ($btot -gt 0) { 100.0 * $bcov / $btot } else { 0.0 }
        $branchText = '{0:N1}% ({1}/{2})' -f $bpct, $bcov, $btot
    }

    $summaryLines += ('{0,-22} {1,-16} {2,-16} {3}' -f $svc, $lineText, $branchText, "backend/$svc/target/site/jacoco/jacoco.xml")
}

$summaryLines += ('=' * 78)
$summaryText = $summaryLines -join [Environment]::NewLine
Write-Host $summaryText
Set-Content -Path (Join-Path $reportDir 'coverage-summary.txt') -Value $summaryText -Encoding UTF8

if ($missing.Count -gt 0) {
    Write-Error ("Missing or invalid JaCoCo coverage reports:`n - " + ($missing -join "`n - "))
    exit 1
}

Write-Host "`nAll $($services.Count) microservices produced valid JaCoCo XML and HTML reports." -ForegroundColor Green
