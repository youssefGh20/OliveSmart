# OliveSmart Config Server

Centralized Git-backed Spring Cloud Config Server (`port 8888`) serving versioned, non-sensitive configuration across all OliveSmart microservices.

- **Spring Boot:** `4.2.1` | **Spring Cloud:** `2026.0.1` (*Paddington SR1*) | **Java:** `21`
- **Port:** `8888` (`127.0.0.1` locally, internal Docker network in Compose)
- **Database / Eureka Dependencies:** None (standalone; zero circular dependency with Eureka Discovery Server)

---

## 1. Configuration Repository Structure (`config-repo/`)

Tracked source files live in `config-repo/` and are synced into a local Git repository (`infrastructure/config-repo-git`, gitignored) on branch `main`:

- `application.yml` — shared Actuator, error hardening, Eureka lease tuning, RabbitMQ exchange names, and logging defaults.
- `application-local.yml` — local loopback Spring Cloud profile (`127.0.0.1`, Postgres `5434`, RabbitMQ `5673`, Eureka `8761`, canonical OAuth issuer `http://localhost:8080`, private Auth URL `http://127.0.0.1:8083`).
- `application-docker.yml` — Docker Compose profile (`postgres:5432`, `rabbitmq:5672`, `discovery-server:8761`, `auth-service:8083`, `ml-service:8085`).
- `application-prod.yml` — hardened production-style defaults (`fail-fast: true`, stricter logging, explicit external env variables).
- `auth-service.yml`, `observation-service.yml`, `analysis-service.yml`, `alert-service.yml`, `api-gateway.yml`, `discovery-server.yml` — per-service ports, schemas, timeouts, multipart limits, and Gateway route tables.

> **Secret Hygiene:** Database passwords, JWT signing keystores/passwords, OAuth2 client secrets, RabbitMQ passwords, and `.env` contents are **never** stored in `config-repo/`. They are injected exclusively through environment variables or mounted read-only secret volumes.

---

## 2. Security & Per-Service Isolation

- `GET /actuator/health` is public with `show-details=never`.
- All configuration endpoints require **HTTP Basic authentication** using environment-provided credentials (`OLIVE_CONFIG_*_PASSWORD`).
- Service principals (`auth-service`, `observation-service`, `analysis-service`, `alert-service`, `api-gateway`, `discovery-server`) are restricted to fetching **only their own application name**; cross-service requests return `403 Forbidden`.
- The administrator principal (`OLIVE_CONFIG_ADMIN_USER`) may inspect any application configuration and `/actuator/info`.
- `/encrypt`, `/decrypt`, and sensitive Actuator endpoints are denied.

---

## 3. Resolution, Labels & Standalone Fallback

- Standard resolution URL: `GET http://127.0.0.1:8888/{application}/{profile}/{label}` (default label `main`).
- Every JSON response includes the exact Git commit SHA in `version`.
- **Fail-fast in Spring Cloud / Docker profiles:** Services run with `OLIVE_CONFIG_ENABLED=true`, `OLIVE_CONFIG_FAIL_FAST=true`, and mandatory `OLIVE_CONFIG_IMPORT=configserver:http://...`, failing startup safely if Config Server is unreachable or rejects credentials.
- **Standalone development/test profile:** Services default to `OLIVE_CONFIG_ENABLED=false` (and `application-test.properties` enforces `spring.cloud.config.enabled=false`) so unit/integration tests and standalone local runs never require Config Server.

---

## 4. Local Startup (Windows PowerShell)

```powershell
# 1. Initialize or refresh local Git-backed config repository (idempotent)
powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\init-config-repo.ps1

# 2. Load .env and start Config Server
Get-Content .\.env | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
    }
}
Set-Location .\backend\config-server
.\mvnw.cmd spring-boot:run
```

Verify configuration retrieval (authenticated):
```powershell
$cred = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("alert-service:$($env:OLIVE_CONFIG_ALERT_PASSWORD)"))
Invoke-RestMethod -Uri 'http://127.0.0.1:8888/alert-service/local/main' -Headers @{ Authorization = "Basic $cred" }
```
