<#
.SYNOPSIS
Idempotently provisions the dedicated PostgreSQL role (olivesmart_analysis),
analysis_db, and analysis_test_db inside the existing OliveSmart PostgreSQL Docker container.

Never modifies observation_db, auth_db, or Docker volumes.
#>
[CmdletBinding()]
param(
    [string]$ContainerName = 'olivesmart-postgres-1',
    [string]$AdminUser = 'olivesmart',
    [string]$AnalysisUser = 'olivesmart_analysis',
    [string]$AnalysisDb = 'analysis_db',
    [string]$AnalysisTestDb = 'analysis_test_db',
    [string]$AnalysisSchema = 'olivesmart_analysis',
    [string]$EnvFile = ''
)

$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($EnvFile)) {
    $repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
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

$analysisPassword = $env:OLIVE_ANALYSIS_DB_PASSWORD
if ([string]::IsNullOrWhiteSpace($analysisPassword) -or $analysisPassword -like 'replace_*') {
    throw 'OLIVE_ANALYSIS_DB_PASSWORD must be set in the environment or .env before provisioning analysis_db.'
}

$escapedPassword = $analysisPassword.Replace("'", "''")

function Invoke-Psql([string]$Database, [string]$Sql) {
    $Sql | docker exec -i $ContainerName psql -v ON_ERROR_STOP=1 -U $AdminUser -d $Database
    if ($LASTEXITCODE -ne 0) {
        throw "psql failed against database '$Database' (exit code $LASTEXITCODE)"
    }
}

Write-Host "Provisioning dedicated role '$AnalysisUser' in container '$ContainerName'..."
$roleSql = @"
DO `$`$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '$AnalysisUser') THEN
        CREATE ROLE $AnalysisUser LOGIN PASSWORD '$escapedPassword' NOSUPERUSER NOCREATEDB NOCREATEROLE;
    ELSE
        ALTER ROLE $AnalysisUser WITH LOGIN PASSWORD '$escapedPassword';
    END IF;
END
`$`$;
"@
Invoke-Psql -Database 'postgres' -Sql $roleSql

foreach ($dbName in @($AnalysisDb, $AnalysisTestDb)) {
    $existsRaw = docker exec $ContainerName psql -U $AdminUser -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname = '$dbName'"
    if ($LASTEXITCODE -ne 0) { throw "Failed checking existence of database '$dbName'" }
    $exists = if ($null -eq $existsRaw) { '' } else { ($existsRaw -join '').Trim() }

    if ($exists -ne '1') {
        Write-Host "Creating database '$dbName' owned by '$AnalysisUser'..."
        Invoke-Psql -Database 'postgres' -Sql "CREATE DATABASE $dbName OWNER $AnalysisUser ENCODING 'UTF8';"
    } else {
        Write-Host "Database '$dbName' already exists (preserving existing data)."
    }

    Write-Host "Ensuring schema '$AnalysisSchema' exists in '$dbName'..."
    $schemaSql = @"
CREATE SCHEMA IF NOT EXISTS $AnalysisSchema AUTHORIZATION $AnalysisUser;
ALTER DATABASE $dbName OWNER TO $AnalysisUser;
ALTER ROLE $AnalysisUser IN DATABASE $dbName SET search_path TO $AnalysisSchema;
REVOKE ALL ON DATABASE $dbName FROM PUBLIC;
GRANT CONNECT ON DATABASE $dbName TO $AnalysisUser;
GRANT ALL ON SCHEMA $AnalysisSchema TO $AnalysisUser;
"@
    Invoke-Psql -Database $dbName -Sql $schemaSql
}

# Enforce strict isolation from observation_db and auth_db
Write-Host "Enforcing database isolation on observation_db and auth_db..."
$isolationSql = @"
REVOKE ALL ON DATABASE observation_db FROM $AnalysisUser;
REVOKE ALL ON DATABASE auth_db FROM $AnalysisUser;
"@
Invoke-Psql -Database 'postgres' -Sql $isolationSql

Write-Host "Analysis database provisioning completed successfully."
