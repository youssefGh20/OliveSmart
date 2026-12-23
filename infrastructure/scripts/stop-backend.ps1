<#
.SYNOPSIS
    Cleanly stops all locally started OliveSmart backend services without touching Docker volumes.
.PARAMETER StopDocker
    Also runs 'docker compose stop' on postgres and rabbitmq (preserves all volumes and data).
#>
[CmdletBinding()]
param(
    [switch]$StopDocker
)

$ErrorActionPreference = 'SilentlyContinue'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$pidFile  = Join-Path $repoRoot 'logs\backend.pids.json'

if (Test-Path $pidFile) {
    $entries = Get-Content $pidFile -Raw | ConvertFrom-Json
    foreach ($entry in @($entries)) {
        if ($entry.pid) {
            $proc = Get-Process -Id $entry.pid -ErrorAction SilentlyContinue
            if ($proc) {
                Stop-Process -Id $entry.pid -Force -ErrorAction SilentlyContinue
                Write-Host "Stopped $($entry.name) (PID $($entry.pid))"
            }
        }
    }
    Remove-Item $pidFile -Force -ErrorAction SilentlyContinue
}

# Also catch any backend listener still bound on OliveSmart ports (e.g. started manually via mvnw)
$backendPorts = @(8080, 8082, 8083, 8084, 8085, 8086, 8761, 8888)
foreach ($port in $backendPorts) {
    $conns = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue
    foreach ($c in $conns) {
        if ($c.OwningProcess -gt 4) {
            Stop-Process -Id $c.OwningProcess -Force -ErrorAction SilentlyContinue
            Write-Host "Stopped process PID $($c.OwningProcess) on port $port"
        }
    }
}

if ($StopDocker) {
    Push-Location $repoRoot
    try {
        docker compose stop
    } finally {
        Pop-Location
    }
}

Write-Host 'All OliveSmart backend services stopped.' -ForegroundColor Green
