<#
.SYNOPSIS
Idempotently generates a persistent 2048-bit RSA PKCS12 keystore for Auth Service JWT signing.
Does not overwrite an existing keystore unless -Force is specified.
#>
[CmdletBinding()]
param(
    [string]$EnvFile = '',
    [switch]$Force
)

$ErrorActionPreference = 'Stop'

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ([string]::IsNullOrWhiteSpace($EnvFile)) {
    $EnvFile = Join-Path $repoRoot '.env'
}

if (Test-Path $EnvFile) {
    Get-Content $EnvFile | ForEach-Object {
        if ($_ -match '^([^#=]+)=(.*)$') {
            $k = $matches[1].Trim()
            $v = $matches[2].Trim()
            if ([string]::IsNullOrEmpty([Environment]::GetEnvironmentVariable($k, 'Process'))) {
                [Environment]::SetEnvironmentVariable($k, $v, 'Process')
            }
        }
    }
}

$keystorePath = $env:OLIVE_AUTH_KEYSTORE_PATH
if ([string]::IsNullOrWhiteSpace($keystorePath)) {
    $keystorePath = Join-Path $repoRoot 'secrets\auth-jwt.p12'
} elseif (-not [System.IO.Path]::IsPathRooted($keystorePath)) {
    # Interpret default relative path from backend/auth-service or repo root consistently
    $normalized = $keystorePath -replace '^\.\.[/\\]\.\.[/\\]', ''
    $keystorePath = Join-Path $repoRoot $normalized
}

$keystorePassword = $env:OLIVE_AUTH_KEYSTORE_PASSWORD
if ([string]::IsNullOrWhiteSpace($keystorePassword) -or $keystorePassword -like 'replace_*') {
    throw 'OLIVE_AUTH_KEYSTORE_PASSWORD must be set in the environment or .env (min 6 characters).'
}
if ($keystorePassword.Length -lt 6) {
    throw 'OLIVE_AUTH_KEYSTORE_PASSWORD must be at least 6 characters for PKCS12.'
}

$alias = if ([string]::IsNullOrWhiteSpace($env:OLIVE_AUTH_KEY_ALIAS)) { 'olivesmart-auth-jwt' } else { $env:OLIVE_AUTH_KEY_ALIAS }

if ((Test-Path $keystorePath) -and -not $Force) {
    Write-Host "Keystore already exists at '$keystorePath'. Preserving existing signing key."
    exit 0
}

$parentDir = Split-Path -Parent $keystorePath
if (-not (Test-Path $parentDir)) {
    New-Item -ItemType Directory -Path $parentDir -Force | Out-Null
}
if ((Test-Path $keystorePath) -and $Force) {
    Remove-Item -Path $keystorePath -Force
}

$keytool = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\keytool.exe'))) {
    Join-Path $env:JAVA_HOME 'bin\keytool.exe'
} else {
    'keytool'
}

Write-Host "Generating persistent RSA-2048 PKCS12 keystore at '$keystorePath' (alias '$alias')..."
# keytool writes informational status lines to stderr; avoid PowerShell 5.1 NativeCommandError under Stop mode
$prevEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
try {
    & $keytool -genkeypair `
        -alias $alias `
        -keyalg RSA `
        -keysize 2048 `
        -sigalg SHA256withRSA `
        -storetype PKCS12 `
        -keystore $keystorePath `
        -storepass $keystorePassword `
        -keypass $keystorePassword `
        -validity 3650 `
        -dname 'CN=olivesmart-auth-service, OU=OliveSmart, O=OliveSmart, L=Meknes, C=MA' 2>&1 | ForEach-Object { Write-Host $_.ToString() }
    $keytoolExit = $LASTEXITCODE
} finally {
    $ErrorActionPreference = $prevEap
}

if ($keytoolExit -ne 0) {
    throw "keytool failed with exit code $keytoolExit"
}

Write-Host "Persistent JWT signing keystore created successfully."
