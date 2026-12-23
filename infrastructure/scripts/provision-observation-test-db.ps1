<#
.SYNOPSIS
Idempotently provisions an isolated PostgreSQL+PostGIS test database (observation_test_db)
inside the existing OliveSmart PostgreSQL container so observation-service integration tests
never mutate the real observation_db dataset.
#>
[CmdletBinding()]
param(
    [string]$ContainerName = 'olivesmart-postgres-1',
    [string]$AdminUser = 'olivesmart',
    [string]$TestDb = 'observation_test_db',
    [string]$Schema = 'olivesmart'
)

$ErrorActionPreference = 'Stop'

$existsRaw = docker exec $ContainerName psql -U $AdminUser -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname = '$TestDb'"
if ($LASTEXITCODE -ne 0) {
    throw "Failed checking existence of database '$TestDb'"
}
$exists = if ($null -eq $existsRaw) { '' } else { ($existsRaw -join '').Trim() }

if ($exists -ne '1') {
    Write-Host "Creating isolated test database '$TestDb'..."
    "CREATE DATABASE $TestDb OWNER $AdminUser ENCODING 'UTF8';" | docker exec -i $ContainerName psql -v ON_ERROR_STOP=1 -U $AdminUser -d postgres
    if ($LASTEXITCODE -ne 0) { throw "Failed creating '$TestDb'" }
} else {
    Write-Host "Test database '$TestDb' already exists."
}

$initSql = @"
CREATE EXTENSION IF NOT EXISTS postgis WITH SCHEMA public;
CREATE SCHEMA IF NOT EXISTS $Schema AUTHORIZATION $AdminUser;
"@
$initSql | docker exec -i $ContainerName psql -v ON_ERROR_STOP=1 -U $AdminUser -d $TestDb
if ($LASTEXITCODE -ne 0) { throw "Failed initializing PostGIS/schema in '$TestDb'" }

Write-Host "Isolated test database '$TestDb' is ready."
