<#
.SYNOPSIS
    Stage 2 CI pre-flight validator for the OliveSmart Jenkins pipeline on Windows.
.DESCRIPTION
    - Verifies Java (21+), Git, Docker, and Maven Wrapper across all 7 Java microservices.
    - Verifies required Jenkins Credential environment variables are present (never prints values).
    - Performs read-only verification of the 4 isolated PostgreSQL test databases and RabbitMQ
      test broker (never modifies production agricultural databases).
    - Ensures an ephemeral workspace-local PKCS12 keystore exists for auth-service tests.
    - Checks that SonarQube is reachable and UP.
#>
[CmdletBinding()]
param(
    [string]$PostgresContainer = 'olivesmart-postgres-1',
    [string]$RabbitContainer = 'olivesmart-rabbitmq-1',
    [string]$PostgresAdminUser = 'olivesmart',
    [string]$SonarUrl = 'http://localhost:9000'
)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path

# Helper to run native executables safely under Windows PowerShell 5.1 where stderr lines
# (such as `java -version`, `keytool`, or `psql` notices) would otherwise trigger NativeCommandError.
function Invoke-NativeCapture {
    param(
        [Parameter(Mandatory = $true)][scriptblock]$Command
    )
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $Command 2>&1 | ForEach-Object { $_.ToString() }
        return [PSCustomObject]@{
            ExitCode = $LASTEXITCODE
            Output   = @($output)
        }
    } finally {
        $ErrorActionPreference = $prev
    }
}

$services = @(
    'config-server',
    'discovery-server',
    'auth-service',
    'observation-service',
    'analysis-service',
    'alert-service',
    'api-gateway'
)

Write-Host '=== 1. Verifying Toolchain (Java, Git, Docker, Maven Wrapper) ===' -ForegroundColor Cyan

# Java (writes version info to stderr)
$javaCmd = Get-Command java -ErrorAction SilentlyContinue
if (-not $javaCmd) { throw 'Java executable not found in PATH.' }
$javaRes = Invoke-NativeCapture { & java -version }
if ($javaRes.ExitCode -ne 0) { throw "java -version failed with exit code $($javaRes.ExitCode)" }
$javaVersionOut = $javaRes.Output -join "`n"
Write-Host $javaVersionOut
if ($javaVersionOut -match 'version "(\d+)') {
    $major = [int]$Matches[1]
    if ($major -lt 21) {
        throw "Java 21+ is required (detected major version $major)."
    }
}

# Git
$gitCmd = Get-Command git -ErrorAction SilentlyContinue
if (-not $gitCmd) { throw 'Git executable not found in PATH.' }
$gitRes = Invoke-NativeCapture { & git --version }
if ($gitRes.ExitCode -ne 0) { throw "git --version failed with exit code $($gitRes.ExitCode)" }
Write-Host ($gitRes.Output -join "`n")

# Docker
$dockerCmd = Get-Command docker -ErrorAction SilentlyContinue
if (-not $dockerCmd) { throw 'Docker CLI not found in PATH.' }
$dockerRes = Invoke-NativeCapture { & docker --version }
if ($dockerRes.ExitCode -ne 0) { throw "docker --version failed with exit code $($dockerRes.ExitCode)" }
Write-Host ($dockerRes.Output -join "`n")

# Maven Wrapper per microservice
foreach ($svc in $services) {
    $mvnw = Join-Path $repoRoot "backend\$svc\mvnw.cmd"
    $pom  = Join-Path $repoRoot "backend\$svc\pom.xml"
    if (-not (Test-Path $mvnw)) { throw "Missing Maven Wrapper: $mvnw" }
    if (-not (Test-Path $pom))  { throw "Missing pom.xml: $pom" }
}
Write-Host "Verified mvnw.cmd and pom.xml for all $($services.Count) microservices."

Write-Host "`n=== 2. Verifying Required CI Credentials (values redacted) ===" -ForegroundColor Cyan
$requiredEnvVars = @(
    'OLIVE_DB_PASSWORD',
    'OLIVE_AUTH_DB_PASSWORD',
    'OLIVE_AUTH_KEYSTORE_PASSWORD',
    'OLIVE_ANALYSIS_DB_PASSWORD',
    'OLIVE_ALERT_DB_PASSWORD',
    'OLIVE_RABBIT_PASSWORD'
)
$missingVars = @()
foreach ($varName in $requiredEnvVars) {
    $val = [Environment]::GetEnvironmentVariable($varName, 'Process')
    if ([string]::IsNullOrWhiteSpace($val)) {
        $missingVars += $varName
    } else {
        Write-Host "  [OK] $varName is set"
    }
}
if ($missingVars.Count -gt 0) {
    throw "Missing required CI environment variables (bind via Jenkins Credentials): $($missingVars -join ', ')"
}

Write-Host "`n=== 3. Verifying Isolated PostgreSQL Test Databases (read-only) ===" -ForegroundColor Cyan

function Test-TcpPort([string]$HostName, [int]$Port) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $client.BeginConnect($HostName, $Port, $null, $null)
        $connected = $iar.AsyncWaitHandle.WaitOne(3000, $false)
        if ($connected) {
            $client.EndConnect($iar)
            return $true
        }
        return $false
    } catch {
        return $false
    } finally {
        $client.Dispose()
    }
}

# Auto-discover container name by published port if default name differs
$pgCheckRes = Invoke-NativeCapture { & docker ps --filter "name=^/$PostgresContainer$" --format '{{.Names}}' }
if ($pgCheckRes.ExitCode -ne 0 -or [string]::IsNullOrWhiteSpace(($pgCheckRes.Output -join '').Trim())) {
    $pgAutoRes = Invoke-NativeCapture { & docker ps --filter 'publish=5434' --format '{{.Names}}' }
    $pgAuto = ($pgAutoRes.Output | Select-Object -First 1)
    if ($pgAutoRes.ExitCode -eq 0 -and -not [string]::IsNullOrWhiteSpace($pgAuto)) {
        $PostgresContainer = $pgAuto.Trim()
    } else {
        throw "PostgreSQL container is not running (expected '$PostgresContainer' or container publishing port 5434)."
    }
}
if (-not (Test-TcpPort -HostName '127.0.0.1' -Port 5434)) {
    throw 'PostgreSQL TCP port 127.0.0.1:5434 is not accepting connections.'
}
Write-Host "  [OK] PostgreSQL container '$PostgresContainer' is running on 127.0.0.1:5434"

# Verify all 4 isolated test databases & schemas exist without touching production DBs
$testDatabases = @(
    @{ Db = 'observation_test_db'; Schema = 'olivesmart';          RequirePostGis = $true  },
    @{ Db = 'auth_test_db';        Schema = 'olivesmart_auth';     RequirePostGis = $false },
    @{ Db = 'analysis_test_db';    Schema = 'olivesmart_analysis'; RequirePostGis = $false },
    @{ Db = 'alert_test_db';       Schema = 'olivesmart_alert';    RequirePostGis = $false }
)

foreach ($entry in $testDatabases) {
    $db = $entry.Db
    $schema = $entry.Schema
    $dbRes = Invoke-NativeCapture { & docker exec $PostgresContainer psql -U $PostgresAdminUser -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname = '$db'" }
    if ($dbRes.ExitCode -ne 0 -or (($dbRes.Output -join '').Trim() -ne '1')) {
        throw "Isolated test database '$db' does not exist in '$PostgresContainer'. Run the provisioning script in infrastructure\scripts\ first."
    }

    $schemaRes = Invoke-NativeCapture { & docker exec $PostgresContainer psql -U $PostgresAdminUser -d $db -tAc "SELECT 1 FROM information_schema.schemata WHERE schema_name = '$schema'" }
    if ($schemaRes.ExitCode -ne 0 -or (($schemaRes.Output -join '').Trim() -ne '1')) {
        throw "Schema '$schema' is missing inside isolated test database '$db'."
    }

    if ($entry.RequirePostGis) {
        $pgisRes = Invoke-NativeCapture { & docker exec $PostgresContainer psql -U $PostgresAdminUser -d $db -tAc "SELECT 1 FROM pg_extension WHERE extname = 'postgis'" }
        if ($pgisRes.ExitCode -ne 0 -or (($pgisRes.Output -join '').Trim() -ne '1')) {
            throw "PostGIS extension is missing in '$db'. Run infrastructure\scripts\provision-observation-test-db.ps1."
        }
    }
    Write-Host "  [OK] Isolated DB '$db' (schema '$schema') verified"
}

Write-Host "`n=== 4. Verifying RabbitMQ Test Infrastructure ===" -ForegroundColor Cyan
$rmqCheckRes = Invoke-NativeCapture { & docker ps --filter "name=^/$RabbitContainer$" --format '{{.Names}}' }
if ($rmqCheckRes.ExitCode -ne 0 -or [string]::IsNullOrWhiteSpace(($rmqCheckRes.Output -join '').Trim())) {
    $rmqAutoRes = Invoke-NativeCapture { & docker ps --filter 'publish=5673' --format '{{.Names}}' }
    $rmqAuto = ($rmqAutoRes.Output | Select-Object -First 1)
    if ($rmqAutoRes.ExitCode -eq 0 -and -not [string]::IsNullOrWhiteSpace($rmqAuto)) {
        $RabbitContainer = $rmqAuto.Trim()
    } else {
        throw "RabbitMQ container is not running (expected '$RabbitContainer' or container publishing port 5673)."
    }
}
if (-not (Test-TcpPort -HostName '127.0.0.1' -Port 5673)) {
    throw 'RabbitMQ AMQP port 127.0.0.1:5673 is not accepting connections.'
}
$rmqPingRes = Invoke-NativeCapture { & docker exec $RabbitContainer rabbitmq-diagnostics -q ping }
if ($rmqPingRes.ExitCode -ne 0) {
    throw "RabbitMQ diagnostics ping failed inside container '$RabbitContainer'."
}
Write-Host "  [OK] RabbitMQ container '$RabbitContainer' is healthy on 127.0.0.1:5673"

Write-Host "`n=== 5. Ensuring Workspace-Local Ephemeral Keystore for auth-service Tests ===" -ForegroundColor Cyan
$keystoreFile = Join-Path $repoRoot 'secrets\auth-jwt.p12'
if (-not (Test-Path $keystoreFile)) {
    Write-Host "  Workspace keystore not found at '$keystoreFile'; generating ephemeral CI keystore..."
    $env:OLIVE_AUTH_KEYSTORE_PATH = $keystoreFile
    & (Join-Path $repoRoot 'infrastructure\scripts\generate-auth-keystore.ps1') -EnvFile ''
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $keystoreFile)) {
        throw 'Failed to generate workspace-local PKCS12 keystore for auth-service tests.'
    }
} else {
    Write-Host "  [OK] Workspace keystore present at '$keystoreFile'"
}

Write-Host "`n=== 6. Verifying SonarQube Availability ($SonarUrl) ===" -ForegroundColor Cyan
try {
    $sonarStatus = Invoke-RestMethod -Uri "$($SonarUrl.TrimEnd('/'))/api/system/status" -TimeoutSec 10
    if ($sonarStatus.status -ne 'UP') {
        throw "SonarQube at $SonarUrl returned status '$($sonarStatus.status)' (expected UP)."
    }
    Write-Host "  [OK] SonarQube is UP (version $($sonarStatus.version))"
} catch {
    throw "SonarQube is not reachable at $SonarUrl : $($_.Exception.Message)"
}

Write-Host "`nEnvironment validation passed successfully." -ForegroundColor Green
