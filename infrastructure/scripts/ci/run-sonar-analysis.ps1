<#
.SYNOPSIS
    Stage 5 CI helper that runs SonarQube analysis for one OliveSmart microservice
    without rebuilding or deleting JaCoCo coverage reports.
.DESCRIPTION
    - Reads SONAR_HOST_URL (from Jenkins withSonarQubeEnv) and SONAR_PROJECT_TOKEN
      (from Jenkins withCredentials). Never logs or persists any token.
    - Verifies target/site/jacoco/jacoco.xml exists prior to scanning.
    - Runs org.sonarsource.scanner.maven:sonar-maven-plugin:sonar with
      -Dsonar.qualitygate.wait=true and -Dsonar.qualitygate.timeout=<seconds>.
    - Records non-sensitive Quality Gate status metadata into ci-reports/sonar-<service>.json
      for consolidated Stage 6 reporting.
    - When -DeferQualityGateFailure is set, Quality Gate ERROR results are recorded for
      Stage 6 enforcement while scanner/auth/network errors still fail Stage 5 immediately.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ServiceDir,

    [Parameter(Mandatory = $true)]
    [string]$ProjectKey,

    [Parameter(Mandatory = $true)]
    [string]$ProjectName,

    [int]$QualityGateTimeoutSeconds = 300,

    [switch]$DeferQualityGateFailure
)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$servicePath = Join-Path $repoRoot "backend\$ServiceDir"
$jacocoXml = Join-Path $servicePath 'target\site\jacoco\jacoco.xml'
$reportDir = Join-Path $repoRoot 'ci-reports'
New-Item -ItemType Directory -Force -Path $reportDir | Out-Null

if (-not (Test-Path $jacocoXml)) {
    throw "Required JaCoCo report not found for '$ServiceDir' at '$jacocoXml'. Refusing to run SonarQube without coverage data."
}

$sonarHost = $env:SONAR_HOST_URL
if ([string]::IsNullOrWhiteSpace($sonarHost)) {
    $sonarHost = 'http://localhost:9000'
}
$sonarHost = $sonarHost.TrimEnd('/')

$sonarToken = $env:SONAR_PROJECT_TOKEN
if ([string]::IsNullOrWhiteSpace($sonarToken)) {
    throw "SONAR_PROJECT_TOKEN environment variable is not set for project '$ProjectKey'."
}

Write-Host "=== Running SonarQube analysis for $ServiceDir ($ProjectKey) ===" -ForegroundColor Cyan
Write-Host "  Server: $sonarHost"
Write-Host "  Coverage report: target/site/jacoco/jacoco.xml"
Write-Host "  Quality Gate wait: true (timeout ${QualityGateTimeoutSeconds}s)"

$junitPaths = 'target/surefire-reports'
if (Test-Path (Join-Path $servicePath 'target\failsafe-reports')) {
    $junitPaths = 'target/surefire-reports,target/failsafe-reports'
}

Push-Location $servicePath
$mvnExit = 0
$prevEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
try {
    & .\mvnw.cmd -B `
        'org.sonarsource.scanner.maven:sonar-maven-plugin:sonar' `
        "-Dsonar.host.url=$sonarHost" `
        "-Dsonar.token=$sonarToken" `
        "-Dsonar.projectKey=$ProjectKey" `
        "-Dsonar.projectName=$ProjectName" `
        '-Dsonar.coverage.jacoco.xmlReportPaths=target/site/jacoco/jacoco.xml' `
        "-Dsonar.junit.reportPaths=$junitPaths" `
        '-Dsonar.qualitygate.wait=true' `
        "-Dsonar.qualitygate.timeout=$QualityGateTimeoutSeconds"
    $mvnExit = $LASTEXITCODE
} finally {
    $ErrorActionPreference = $prevEap
    Pop-Location
}

# Query SonarQube project Quality Gate status via REST API using Basic auth (<token>:)
$qgStatus = 'UNKNOWN'
$failedConditions = @()
try {
    $basicAuth = [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes("${sonarToken}:"))
    $headers = @{ Authorization = "Basic $basicAuth" }
    $encodedKey = [Uri]::EscapeDataString($ProjectKey)
    $qgResp = Invoke-RestMethod -Uri "$sonarHost/api/qualitygates/project_status?projectKey=$encodedKey" -Headers $headers -TimeoutSec 15
    if ($qgResp -and $qgResp.projectStatus) {
        $qgStatus = [string]$qgResp.projectStatus.status
        if ($qgResp.projectStatus.conditions) {
            foreach ($cond in $qgResp.projectStatus.conditions) {
                if ($cond.status -eq 'ERROR') {
                    $failedConditions += [PSCustomObject]@{
                        metricKey      = $cond.metricKey
                        comparator     = $cond.comparator
                        errorThreshold = $cond.errorThreshold
                        actualValue    = $cond.actualValue
                    }
                }
            }
        }
    }
} catch {
    Write-Warning "Could not query Quality Gate API for '$ProjectKey': $($_.Exception.Message)"
}

$record = [PSCustomObject]@{
    service          = $ServiceDir
    projectKey       = $ProjectKey
    projectName      = $ProjectName
    mavenExitCode    = $mvnExit
    qualityGate      = $qgStatus
    failedConditions = $failedConditions
    dashboardUrl     = "$sonarHost/dashboard?id=$([Uri]::EscapeDataString($ProjectKey))"
    analyzedAtUtc    = (Get-Date).ToUniversalTime().ToString('o')
}
$record | ConvertTo-Json -Depth 5 | Set-Content -Path (Join-Path $reportDir "sonar-$ServiceDir.json") -Encoding UTF8

if ($mvnExit -ne 0) {
    if ($DeferQualityGateFailure -and $qgStatus -eq 'ERROR') {
        Write-Warning "Quality Gate FAILED for $ServiceDir ($ProjectKey). Recording failure for Stage 6 Quality Gate enforcement."
        exit 0
    }
    throw "SonarQube analysis failed for $ServiceDir ($ProjectKey) with exit code $mvnExit (Quality Gate status: $qgStatus)."
}

Write-Host "  [OK] SonarQube analysis completed for $ServiceDir (Quality Gate: $qgStatus)" -ForegroundColor Green
