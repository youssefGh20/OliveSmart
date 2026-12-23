<#
.SYNOPSIS
Idempotently provisions the dedicated PostgreSQL role (olivesmart_alert),
alert_db, and alert_test_db inside the existing OliveSmart PostgreSQL Docker container.

Never modifies observation_db, auth_db, analysis_db, or Docker volumes.
#>
[CmdletBinding()]
param(
    [string]$ContainerName = 'olivesmart-postgres-1',
    [string]$AdminUser = 'olivesmart',
    [string]$AlertUser = 'olivesmart_alert',
    [string]$AlertDb = 'alert_db',
    [string]$AlertTestDb = 'alert_test_db',
    [string]$AlertSchema = 'olivesmart_alert',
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

$alertPassword = $env:OLIVE_ALERT_DB_PASSWORD
if ([string]::IsNullOrWhiteSpace($alertPassword) -or $alertPassword -like 'replace_*') {
    throw 'OLIVE_ALERT_DB_PASSWORD must be set in the environment or .env before provisioning alert_db.'
}

$escapedPassword = $alertPassword.Replace("'", "''")

function Invoke-Psql([string]$Database, [string]$Sql) {
    $Sql | docker exec -i $ContainerName psql -v ON_ERROR_STOP=1 -U $AdminUser -d $Database
    if ($LASTEXITCODE -ne 0) {
        throw "psql failed against database '$Database' (exit code $LASTEXITCODE)"
    }
}

Write-Host "Provisioning dedicated role '$AlertUser' in container '$ContainerName'..."
$roleSql = @"
DO `$`$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '$AlertUser') THEN
        CREATE ROLE $AlertUser LOGIN PASSWORD '$escapedPassword' NOSUPERUSER NOCREATEDB NOCREATEROLE;
    ELSE
        ALTER ROLE $AlertUser WITH LOGIN PASSWORD '$escapedPassword';
    END IF;
END
`$`$;
"@
Invoke-Psql -Database 'postgres' -Sql $roleSql

foreach ($dbName in @($AlertDb, $AlertTestDb)) {
    $existsRaw = docker exec $ContainerName psql -U $AdminUser -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname = '$dbName'"
    if ($LASTEXITCODE -ne 0) { throw "Failed checking existence of database '$dbName'" }
    $exists = if ($null -eq $existsRaw) { '' } else { ($existsRaw -join '').Trim() }

    if ($exists -ne '1') {
        Write-Host "Creating database '$dbName' owned by '$AlertUser'..."
        Invoke-Psql -Database 'postgres' -Sql "CREATE DATABASE $dbName OWNER $AlertUser ENCODING 'UTF8';"
    } else {
        Write-Host "Database '$dbName' already exists (preserving existing data)."
    }

    Write-Host "Ensuring schema '$AlertSchema' exists in '$dbName'..."
    $schemaSql = @"
CREATE SCHEMA IF NOT EXISTS $AlertSchema AUTHORIZATION $AlertUser;
ALTER DATABASE $dbName OWNER TO $AlertUser;
ALTER ROLE $AlertUser IN DATABASE $dbName SET search_path TO $AlertSchema;
REVOKE ALL ON DATABASE $dbName FROM PUBLIC;
GRANT CONNECT ON DATABASE $dbName TO $AlertUser;
GRANT ALL ON SCHEMA $AlertSchema TO $AlertUser;
"@
    Invoke-Psql -Database $dbName -Sql $schemaSql
}

# Enforce strict isolation from observation_db, auth_db, and analysis_db
Write-Host "Enforcing database isolation on observation_db, auth_db, and analysis_db..."
$isolationSql = @"
REVOKE ALL ON DATABASE observation_db FROM $AlertUser;
REVOKE ALL ON DATABASE auth_db FROM $AlertUser;
REVOKE ALL ON DATABASE analysis_db FROM $AlertUser;
"@
Invoke-Psql -Database 'postgres' -Sql $isolationSql

Write-Host "Alert database provisioning completed successfully."
