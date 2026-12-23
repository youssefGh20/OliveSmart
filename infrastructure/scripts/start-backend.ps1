<#
.SYNOPSIS
    Starts the entire OliveSmart backend stack locally (Docker Postgres/RabbitMQ + all 8 backend services).
.DESCRIPTION
    - Ensures Docker PostgreSQL (5434) and RabbitMQ (5673) are running (never resets volumes).
    - Syncs config-repo into the local Git repository for Config Server.
    - Optionally rebuilds updated Java JARs when -Rebuild is passed (fast offline Maven build).
    - Launches all 8 backend services in strict dependency order with low-RAM JVM limits (~1.8 GB total)
      and waits for each health endpoint and Eureka registration.
    - Saves process PIDs into logs/backend.pids.json so stop-backend.ps1 can stop everything cleanly.
.PARAMETER Rebuild
    Rebuilds all 7 Java service JARs offline before starting (use after modifying Java source code).
.PARAMETER DisableMlWorker
    Sets OLIVE_ML_WORKER_ENABLED=false (still serves /internal/models without consuming RabbitMQ jobs).
#>
[CmdletBinding()]
param(
    [switch]$Rebuild,
    [switch]$DisableMlWorker
)

$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$logDir   = Join-Path $repoRoot 'logs'
$pidFile  = Join-Path $logDir 'backend.pids.json'
New-Item -ItemType Directory -Force -Path $logDir | Out-Null

# 1. Stop any previously launched backend processes tracked in logs/backend.pids.json
if (Test-Path $pidFile) {
    Write-Host 'Stopping previously running OliveSmart backend processes...' -ForegroundColor Yellow
    & (Join-Path $PSScriptRoot 'stop-backend.ps1')
}

# 2. Ensure Docker Postgres & RabbitMQ are running
Write-Host '1. Starting Docker PostgreSQL & RabbitMQ...' -ForegroundColor Cyan
Push-Location $repoRoot
try {
    docker compose up -d postgres rabbitmq | Out-Null
} finally {
    Pop-Location
}

# 3. Sync Git-backed config-repo
Write-Host '2. Syncing local Git config-repo...' -ForegroundColor Cyan
& (Join-Path $PSScriptRoot 'init-config-repo.ps1')

# 4. Load .env & Spring Cloud local variables (canonical Gateway issuer = http://localhost:8080)
$envPath = Join-Path $repoRoot '.env'
if (-not (Test-Path $envPath)) {
    throw "Missing $envPath. Copy .env.example to .env and fill your local passwords first."
}
Get-Content $envPath | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
    }
}

$env:OLIVE_AUTH_KEYSTORE_PATH = Join-Path $repoRoot 'secrets\auth-jwt.p12'
$env:OLIVE_AUTH_ISSUER        = 'http://localhost:8080'
$env:OLIVE_AUTH_BASE_URL      = 'http://127.0.0.1:8083'
$env:OLIVE_AUTH_JWKS_URI      = 'http://127.0.0.1:8083/oauth2/jwks'
$env:OLIVE_CONFIG_ENABLED     = 'true'
$env:OLIVE_CONFIG_FAIL_FAST   = 'true'
$env:OLIVE_CONFIG_IMPORT      = 'configserver:http://127.0.0.1:8888'
$env:OLIVE_EUREKA_ENABLED     = 'true'
$env:SPRING_PROFILES_ACTIVE   = 'local'
$env:OLIVE_ML_WORKER_ENABLED  = if ($DisableMlWorker) { 'false' } else { 'true' }
$env:MAVEN_OPTS               = '-Xms64m -Xmx384m -XX:+UseSerialGC -XX:TieredStopAtLevel=1'

$javaServices = @(
    'config-server',
    'discovery-server',
    'auth-service',
    'observation-service',
    'analysis-service',
    'alert-service',
    'api-gateway'
)

# 5. Build any missing JARs (or all 7 if -Rebuild is passed)
foreach ($svc in $javaServices) {
    $jarPath = Join-Path $repoRoot "backend\$svc\target\$svc-0.0.1-SNAPSHOT.jar"
    if ($Rebuild -or -not (Test-Path $jarPath)) {
        Write-Host "   Building $svc JAR (offline)..." -ForegroundColor Yellow
        Push-Location (Join-Path $repoRoot "backend\$svc")
        try {
            .\mvnw.cmd -o package -DskipTests
            if ($LASTEXITCODE -ne 0) { throw "Maven build failed for $svc" }
        } finally {
            Pop-Location
        }
    }
}

$javaExe = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java' }
$mlUvicorn = Join-Path $repoRoot 'backend\ml-service\.venv\Scripts\uvicorn.exe'
$started = @()

function Save-Pids {
    $started | ConvertTo-Json | Set-Content -Path $pidFile -Encoding UTF8
}

function Start-JavaSvc($name, $heapMax = '256m', $extraArgs = @()) {
    $jar = Join-Path $repoRoot "backend\$name\target\$name-0.0.1-SNAPSHOT.jar"
    $args = @('-Xms48m', "-Xmx$heapMax", '-XX:+UseSerialGC', '-jar', $jar) + $extraArgs
    $p = Start-Process -FilePath $javaExe -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $logDir "$name.out.log") `
        -RedirectStandardError  (Join-Path $logDir "$name.err.log") `
        -ArgumentList $args
    $script:started += [PSCustomObject]@{ name = $name; pid = $p.Id }
    Save-Pids
    Write-Host "   Started $name (PID $($p.Id))"
}

function Wait-Health($name, $url, $timeoutSec = 90) {
    $dl = (Get-Date).AddSeconds($timeoutSec)
    while ((Get-Date) -lt $dl) {
        try {
            $h = Invoke-RestMethod -Uri $url -TimeoutSec 2
            if ($h.status -eq 'UP' -or $h.status -eq 'ok') {
                Write-Host "   [UP] $name ($url)" -ForegroundColor Green
                return
            }
        } catch {}
        Start-Sleep -Milliseconds 800
    }
    throw "Timed out waiting for $name at $url. Inspect logs\$name.out.log and logs\$name.err.log"
}

Write-Host '3. Starting Config Server (8888)...' -ForegroundColor Cyan
Start-JavaSvc 'config-server' '224m'
Wait-Health   'config-server' 'http://127.0.0.1:8888/actuator/health'

Write-Host '4. Starting Eureka Discovery Server (8761)...' -ForegroundColor Cyan
Start-JavaSvc 'discovery-server' '224m'
Wait-Health   'discovery-server' 'http://127.0.0.1:8761/actuator/health'

Write-Host '5. Starting Auth (8083), Observation (8082), Analysis (8084), Alert (8086), and ML (8085)...' -ForegroundColor Cyan
Start-JavaSvc 'auth-service'        '256m' @('--olivesmart.auth.bootstrap.enabled=false')
Start-JavaSvc 'observation-service' '256m'
Start-JavaSvc 'analysis-service'    '256m'
Start-JavaSvc 'alert-service'       '256m'

if (Test-Path $mlUvicorn) {
    $pMl = Start-Process -FilePath $mlUvicorn -PassThru -WindowStyle Hidden `
        -WorkingDirectory (Join-Path $repoRoot 'backend\ml-service') `
        -RedirectStandardOutput (Join-Path $logDir 'ml-service.out.log') `
        -RedirectStandardError  (Join-Path $logDir 'ml-service.err.log') `
        -ArgumentList @('app.main:app', '--host', '127.0.0.1', '--port', '8085')
    $started += [PSCustomObject]@{ name = 'ml-service'; pid = $pMl.Id }
    Save-Pids
    Write-Host "   Started ml-service (PID $($pMl.Id))"
} else {
    Write-Warning "Python ML venv not found at $mlUvicorn; skipping ml-service."
}

Wait-Health 'auth-service'        'http://127.0.0.1:8083/actuator/health'
Wait-Health 'observation-service' 'http://127.0.0.1:8082/actuator/health'
Wait-Health 'analysis-service'    'http://127.0.0.1:8084/actuator/health'
Wait-Health 'alert-service'       'http://127.0.0.1:8086/actuator/health'
if (Test-Path $mlUvicorn) {
    Wait-Health 'ml-service' 'http://127.0.0.1:8085/health'
}

Write-Host '6. Starting API Gateway (8080)...' -ForegroundColor Cyan
Start-JavaSvc 'api-gateway' '256m'
Wait-Health   'api-gateway' 'http://localhost:8080/actuator/health'

Write-Host '7. Waiting 10s for Eureka registrations & Gateway route cache...' -ForegroundColor Cyan
Start-Sleep -Seconds 10

Write-Host "`nAll OliveSmart backend services are UP!" -ForegroundColor Green
Write-Host "  API Gateway: http://localhost:8080"
Write-Host "  Eureka UI:   http://127.0.0.1:8761"
Write-Host "  Logs folder: $logDir"
Write-Host "  Stop all:    powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\stop-backend.ps1"
