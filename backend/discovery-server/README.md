# OliveSmart Eureka Discovery Server

Standalone Spring Cloud Netflix Eureka registry (`port 8761`) providing service registration, lease renewal, deregistration, and discovery for OliveSmart's Java microservices and API Gateway.

- **Spring Boot:** `4.2.1` | **Spring Cloud:** `2026.0.1` (*Paddington SR1*) | **Java:** `21`
- **Port:** `8761` (`127.0.0.1` locally; private internal network in Docker Compose)
- **Database:** None (does not require PostgreSQL)

---

## 1. Registered Services

| Eureka App Name | Port | Role |
|---|---|---|
| `AUTH-SERVICE` | `8083` | OAuth2 / OIDC Authorization Server, users, roles, study-area grants |
| `OBSERVATION-SERVICE` | `8082` | Sentinel-2 observations, datasets, weather, GeoJSON map |
| `ANALYSIS-SERVICE` | `8084` | Analysis orchestration, worker leases, results, RabbitMQ events |
| `ALERT-SERVICE` | `8086` | Sustained-priority alert ingestion, reviews, audit, CSV export |
| `API-GATEWAY` | `8080` | Public entry point routing via `lb://<service-id>` |

> The Python FastAPI **ML Service (`8085`)** remains private behind its configured internal URL (`OLIVE_ML_BASE_URL`) and does not run an unnecessary Python Eureka client.

---

## 2. Security

- `GET /actuator/health` is public with `show-details=never`.
- All registry operations (`/eureka/**`) and the Eureka dashboard (`/`) require **HTTP Basic authentication** (`OLIVE_EUREKA_USER` / `OLIVE_EUREKA_PASSWORD`).
- CSRF is disabled only for `/eureka/**` (required by Eureka REST clients); browser dashboard routes keep CSRF enabled.
- Never expose port `8761` publicly in production.

---

## 3. Lease Renewal, Eviction & Cache Behavior

Failure detection in Eureka is **eventually consistent, not instantaneous**:
- **Local/Docker profile heartbeat:** Clients renew leases every `10s` (`lease-renewal-interval-in-seconds: 10`), with a `30s` lease expiration window (`lease-expiration-duration-in-seconds: 30`).
- **Server eviction & response cache:** The eviction timer scans every `10s` (`eviction-interval-timer-in-ms: 10000`) and updates the read-only response cache every `5s` (`response-cache-update-interval-ms: 5000`).
- **Client registry cache:** API Gateway and other Eureka clients refresh their local registry cache every `5s` (`registry-fetch-interval-seconds: 5` in `local`/`docker`, `15s` in `prod`).
- **Self-preservation:** Enabled by default (`enable-self-preservation: true`) to protect against network partitions during sudden heartbeat drops.
- Consequently, an abrupt crash without graceful deregistration can take up to ~40–45 seconds in local/Docker mode before all clients stop routing to that instance; graceful shutdown sends an immediate `DELETE /eureka/apps/{app}/{instanceId}`.

---

## 4. Local Startup & Dashboard (Windows PowerShell)

```powershell
Get-Content .\.env | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
    }
}
Set-Location .\backend\discovery-server
.\mvnw.cmd spring-boot:run
```

Dashboard: open `http://127.0.0.1:8761` and sign in with `OLIVE_EUREKA_USER` / `OLIVE_EUREKA_PASSWORD`.
