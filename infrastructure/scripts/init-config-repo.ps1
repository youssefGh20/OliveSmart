<#
.SYNOPSIS
    Initializes or refreshes the local Git-backed Spring Cloud Config repository from tracked config-repo/*.yml files.
.DESCRIPTION
    Creates a clean standalone Git repository in infrastructure/config-repo-git (gitignored) on branch 'main'
    so Spring Cloud Config Server serves real Git-versioned configurations with commit SHA labels without
    requiring an external GitHub account or nested .git submodules inside the main OliveSmart repository.
    Idempotent: re-running only commits when config-repo/*.yml files changed.
#>
[CmdletBinding()]
param(
    [string]$TargetDir = ''
)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$sourceDir = Join-Path $repoRoot 'config-repo'
if ([string]::IsNullOrWhiteSpace($TargetDir)) {
    $TargetDir = Join-Path $repoRoot 'infrastructure\config-repo-git'
}

if (-not (Test-Path $sourceDir)) {
    throw "Source config-repo directory not found: $sourceDir"
}

New-Item -ItemType Directory -Force -Path $TargetDir | Out-Null

# Sync YAML files cleanly without touching .git
Get-ChildItem -Path $TargetDir -File -Filter '*.yml' -ErrorAction SilentlyContinue | Remove-Item -Force
Copy-Item -Path (Join-Path $sourceDir '*.yml') -Destination $TargetDir -Force

Push-Location $TargetDir
try {
    if (-not (Test-Path (Join-Path $TargetDir '.git'))) {
        git init -b main | Out-Null
        git config user.name 'OliveSmart Config'
        git config user.email 'config@olivesmart.local'
    }
    git add -A
    $status = git status --porcelain
    if (-not [string]::IsNullOrWhiteSpace($status)) {
        git commit -m 'Sync OliveSmart centralized Spring Cloud configuration' | Out-Null
    }
    $sha = (git rev-parse --short HEAD).Trim()
    $branch = (git rev-parse --abbrev-ref HEAD).Trim()
    $fileUri = 'file:///' + ($TargetDir -replace '\\', '/')
    Write-Host "Config Git repository ready:" -ForegroundColor Green
    Write-Host "  Path:   $TargetDir"
    Write-Host "  URI:    $fileUri"
    Write-Host "  Branch: $branch"
    Write-Host "  Commit: $sha"
} finally {
    Pop-Location
}
