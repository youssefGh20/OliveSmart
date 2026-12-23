<#
.SYNOPSIS
    Stage 6 CI Quality Gate aggregator and gatekeeper across all 7 OliveSmart microservices.
.DESCRIPTION
    Reads ci-reports/sonar-<service>.json generated during Stage 5 (where
    sonar.qualitygate.wait=true waited for each service's Compute Engine task),
    prints a consolidated Quality Gate report, and fails the pipeline if ANY
    microservice failed its Quality Gate or is missing a valid OK status.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path
$reportDir = Join-Path $repoRoot 'ci-reports'

$services = @(
    @{ Dir = 'config-server';       Key = 'olivesmart-config-server'       },
    @{ Dir = 'discovery-server';    Key = 'olivesmart-discovery-server'    },
    @{ Dir = 'auth-service';        Key = 'olivesmart-auth-service'        },
    @{ Dir = 'observation-service'; Key = 'OliveSmart-Observation-Service' },
    @{ Dir = 'analysis-service';    Key = 'olivesmart-analysis-service'    },
    @{ Dir = 'alert-service';       Key = 'olivesmart-alert-service'       },
    @{ Dir = 'api-gateway';         Key = 'olivesmart-api-gateway'         }
)

$failures = @()
$lines = @()
$lines += 'OliveSmart SonarQube Quality Gate Summary'
$lines += ('=' * 92)
$lines += ('{0,-22} {1,-32} {2,-10} {3}' -f 'Service', 'Project Key', 'QG Status', 'Details')
$lines += ('-' * 92)

foreach ($svc in $services) {
    $jsonPath = Join-Path $reportDir "sonar-$($svc.Dir).json"
    if (-not (Test-Path $jsonPath)) {
        $failures += "$($svc.Dir) ($($svc.Key)): missing Stage 5 analysis result"
        $lines += ('{0,-22} {1,-32} {2,-10} {3}' -f $svc.Dir, $svc.Key, 'MISSING', 'No analysis result recorded')
        continue
    }

    $data = Get-Content -Path $jsonPath -Raw -Encoding UTF8 | ConvertFrom-Json
    $qg = [string]$data.qualityGate
    $mvnCode = [int]$data.mavenExitCode

    $detailParts = @()
    if ($data.failedConditions) {
        foreach ($c in $data.failedConditions) {
            $detailParts += "$($c.metricKey)=$($c.actualValue) (threshold $($c.comparator) $($c.errorThreshold))"
        }
    }
    $details = if ($detailParts.Count -gt 0) { $detailParts -join '; ' } else { [string]$data.dashboardUrl }

    $lines += ('{0,-22} {1,-32} {2,-10} {3}' -f $svc.Dir, $svc.Key, $qg, $details)

    if ($qg -ne 'OK' -or $mvnCode -ne 0) {
        $failures += "$($svc.Dir) ($($svc.Key)): Quality Gate=$qg, exitCode=$mvnCode" + ($(if ($detailParts.Count -gt 0) { " [$($detailParts -join '; ')]" } else { '' }))
    }
}

$lines += ('=' * 92)
$summaryText = $lines -join [Environment]::NewLine
Write-Host $summaryText
Set-Content -Path (Join-Path $reportDir 'quality-gate-summary.txt') -Value $summaryText -Encoding UTF8

if ($failures.Count -gt 0) {
    Write-Error ("SonarQube Quality Gate FAILED for one or more microservices:`n - " + ($failures -join "`n - "))
    exit 1
}

Write-Host "`nAll $($services.Count) microservices PASSED their SonarQube Quality Gate!" -ForegroundColor Green
