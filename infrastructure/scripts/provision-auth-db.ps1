<#
.SYNOPSIS
Idempotently provisions the dedicated PostgreSQL role, auth_db, and auth_test_db
inside the existing OliveSmart PostgreSQL Docker container.

Never modifies observation_db data or resets Docker volumes.
#>
[CmdletBinding()]
param(
    [string]$ContainerName = 'olivesmart-postgres-1',
    [string]$AdminUser = 'olivesmart',
    [string]$AuthUser = 'olivesmart_auth',
    [string]$AuthDb = 'auth_db',
    [string]$AuthTestDb = 'auth_test_db',
    [string]$AuthSchema = 'olivesmart_auth',
    [string]$EnvFile = ''
)

$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($EnvFile)) {
    $repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
    $EnvFile = Join-Path $repoRoot '.env'
}

# Load .env into current process only for missing variables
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

$authPassword = $env:OLIVE_AUTH_DB_PASSWORD
if ([string]::IsNullOrWhiteSpace($authPassword) -or $authPassword -like 'replace_*') {
    throw 'OLIVE_AUTH_DB_PASSWORD must be set in the environment or .env before provisioning auth_db.'
}

$escapedPassword = $authPassword.Replace("'", "''")

function Invoke-Psql([string]$Database, [string]$Sql) {
    $Sql | docker exec -i $ContainerName psql -v ON_ERROR_STOP=1 -U $AdminUser -d $Database
    if ($LASTEXITCODE -ne 0) {
        throw "psql failed against database '$Database' (exit code $LASTEXITCODE)"
    }
}

Write-Host "Provisioning dedicated role '$AuthUser' in container '$ContainerName'..."
$roleSql = @"
DO `$`$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '$AuthUser') THEN
        CREATE ROLE $AuthUser LOGIN PASSWORD '$escapedPassword' NOSUPERUSER NOCREATEDB NOCREATEROLE;
    ELSE
        ALTER ROLE $AuthUser WITH LOGIN PASSWORD '$escapedPassword';
    END IF;
END
`$`$;
"@
Invoke-Psql -Database 'postgres' -Sql $roleSql

foreach ($dbName in @($AuthDb, $AuthTestDb)) {
    $existsRaw = docker exec $ContainerName psql -U $AdminUser -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname = '$dbName'"
    if ($LASTEXITCODE -ne 0) {
        throw "Failed checking existence of database '$dbName'"
    }
    $exists = if ($null -eq $existsRaw) { '' } else { ($existsRaw -join '').Trim() }
    if ($exists -ne '1') {
        Write-Host "Creating database '$dbName' owned by '$AuthUser'..."
        Invoke-Psql -Database 'postgres' -Sql "CREATE DATABASE $dbName OWNER $AuthUser ENCODING 'UTF8';"
    } else {
        Write-Host "Database '$dbName' already exists (preserving existing data)."
    }

    Write-Host "Ensuring schema '$AuthSchema' exists in '$dbName'..."
    $schemaSql = @"
CREATE SCHEMA IF NOT EXISTS $AuthSchema AUTHORIZATION $AuthUser;
ALTER DATABASE $dbName OWNER TO $AuthUser;
ALTER ROLE $AuthUser IN DATABASE $dbName SET search_path TO $AuthSchema;
REVOKE ALL ON DATABASE $dbName FROM PUBLIC;
GRANT CONNECT ON DATABASE $dbName TO $AuthUser;
GRANT ALL ON SCHEMA $AuthSchema TO $AuthUser;
"@
    Invoke-Psql -Database $dbName -Sql $schemaSql
}

# Enforce isolation: auth user cannot connect to observation_db
Write-Host "Enforcing database isolation on observation_db..."
$isolationSql = @"
REVOKE CONNECT ON DATABASE observation_db FROM PUBLIC;
REVOKE ALL ON DATABASE observation_db FROM $AuthUser;
GRANT CONNECT ON DATABASE observation_db TO $AdminUser;
"@
Invoke-Psql -Database 'postgres' -Sql $isolationSql

Write-Host "Auth database provisioning completed successfully."
