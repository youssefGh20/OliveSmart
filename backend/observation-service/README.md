# OliveSmart Observation Service

Satellite observation storage, dataset versioning, geographic visualization, statistics, weather data preparation, and internal data access microservice for **OliveSmart**.

Built with **Java 21**, **Spring Boot 4.2.1**, **Spring Security OAuth2 Resource Server**, **Spring JDBC**, **PostgreSQL / PostGIS**, and **Flyway**. Runs locally on `http://127.0.0.1:8082`.

---

## 1. Security & Authorization Architecture

Observation Service validates RS256 JWTs issued by **Auth Service** (`http://127.0.0.1:8083`) against `/oauth2/jwks` and enforces three ordered `SecurityFilterChain`s (`ObservationSecurityConfig`):

1. **Order 1 — Internal Technical APIs (`/internal/**`)**
   - Accepts **only** technical service tokens (`token_kind=service`, `aud=olivesmart-internal`, valid RS256 signature, issuer, and timestamps with 5s skew).
   - Human access tokens and OIDC ID tokens are rejected (`401`).
   - Scope enforcement:
     - `GET /internal/areas/{areaId}` -> `SCOPE_area:read`
     - `GET /internal/datasets/{datasetId}` -> `SCOPE_dataset:read`
     - `GET /internal/datasets/{datasetId}/observations` -> `SCOPE_dataset:read`
     - `GET /internal/datasets/{datasetId}/weather` -> `SCOPE_dataset:read`
2. **Order 2 — Human Business APIs (`/api/v1/**`)**
   - Accepts **only** human access tokens (`token_kind=user`, `aud=olivesmart-api`, `scope` present; OIDC ID tokens carrying `azp`/`nonce`/`at_hash` and technical service tokens are rejected with `401`).
   - Extracts user UUID strictly from validated JWT `sub` and resolves the true `area_id` for every requested dataset, pixel, or import job from `observation_db` (preventing cross-area UUID swapping).
   - Calls Auth Service `GET /internal/access?userId={userId}&areaId={areaId}` using `observation-service-client` (`client_credentials`, `scope=access:read`) with bounded timeouts (`3s` connect / `5s` read).
   - **Role & grant policy:**
     - `ADMIN`, `AGRONOME`, and `LECTEUR` can consult data for **granted** study areas (`ADMIN` does **not** bypass study-area grants).
     - `AGRONOME` (additive) can import satellite ZIPs and versioned weather CSVs for **granted** study areas.
     - Disabled users or revoked grants receive `403 Forbidden`.
     - If Auth Service is unavailable, Observation Service **fails closed** with `503 Service Unavailable`.
3. **Order 3 — Health & Default Deny (`/**`)**
   - `GET /actuator/health` is accessible locally with `show-details=never`.
   - All other routes are denied by default.

---

## 2. REST & Internal Endpoints

### Human Business APIs (`Authorization: Bearer <human_access_token>`)

| Method | Endpoint | Access Policy |
|---|---|---|
| `GET` | `/api/v1/areas` | Filtered to caller's granted study areas |
| `GET` | `/api/v1/datasets` | Filtered to granted areas (`?areaId=...` requires grant -> `403` if denied) |
| `GET` | `/api/v1/datasets/{id}/stats` | Granted area read (`ADMIN` / `AGRONOME` / `LECTEUR`) |
| `GET` | `/api/v1/datasets/{id}/weather` | Granted area read (optional `fromDate`, `toDate`) |
| `GET` | `/api/v1/observations/map` | Granted area read (GeoJSON, keyset cursor by pixel UUID, optional `bbox`) |
| `GET` | `/api/v1/pixels/{id}/series` | Granted area read (pixel + dataset area match enforced) |
| `GET` | `/api/v1/observations/status` | Authenticated human user |
| `POST` | `/api/v1/imports` | `AGRONOME` + grant on target `areaId` (multipart `.zip`) |
| `GET` | `/api/v1/imports/{id}` | Granted area read (resolved from `import_job` -> `dataset_version`) |
| `POST` | `/api/v1/datasets/{id}/weather-imports` | `AGRONOME` + grant on base dataset's area (multipart `.csv`, creates new immutable `READY` version) |

### Internal Technical APIs (`Authorization: Bearer <service_token>`)

| Method | Endpoint | Required Scope | Notes |
|---|---|---|---|
| `GET` | `/internal/areas/{areaId}` | `area:read` | Study-area existence lookup for Auth Service |
| `GET` | `/internal/datasets/{datasetId}` | `dataset:read` | `READY` metadata, years, counts, `sha256`, weather availability |
| `GET` | `/internal/datasets/{datasetId}/observations` | `dataset:read` | `READY` paginated `observation_ml` records ordered by `(pixel_id, year, week)`, masked `null` invalid indices, optional `fromYear`/`toYear`, `cursorPixelId`/`cursorYear`/`cursorWeek`, `limit` (`1..5000`) |
| `GET` | `/internal/datasets/{datasetId}/weather` | `dataset:read` | `READY` daily weather records (optional `fromDate`/`toDate`), preserving `null`s and provenance |

---

## 3. Versioned Weather CSV Import

Existing `READY` snapshots are **immutable**. Importing weather CSV data via `POST /api/v1/datasets/{baseDatasetId}/weather-imports`:
1. Validates CSV headers (`date` required; optional `temperature_2m_mean`, `temperature_2m_max`, `precipitation_sum`, `et0_fao_evapotranspiration`, `source`, `available_at`) and rejects duplicate dates, malformed dates/timestamps, negative precipitation/ET0, or missing provenance (`source` column or `defaultSource` form field).
2. Preserves blank numeric cells and blank `available_at` as SQL `NULL` (never fabricates values or timestamps).
3. Computes a deterministic combined SHA-256 checksum (`SHA256(rootSha256 + ":weather:" + weatherSha256)`) and creates a **new** `READY` `dataset_version` referencing the root satellite dataset via `parent_dataset_version_id` (`V2__weather_versioning.sql`), leaving the original snapshot completely untouched. Re-importing the exact same CSV is idempotent (`200 OK`).
4. Writes a durable `dataset.imported.v1` event to `observation_outbox` in the same database transaction. `ObservationOutboxPublisher` publishes pending events to RabbitMQ topic exchange `olivesmart.events` with publisher confirmations and `mandatory=true` returns (so unroutable messages remain unpublished until `analysis-service` declares `analysis.dataset.imported`).

### Verified Local Weather-Enriched Dataset
- **Base satellite dataset:** `190dd400-30df-4b78-b1aa-125c51d32c95` (`11,173` pixels, `2,904,979` observations, `2,128,814` valid, `0` weather days — untouched)
- **Weather-enriched dataset:** `1fbe60a3-1301-45be-8da6-b7ada8743f0b` (`11,173` pixels, `2,904,979` observations, `2,128,814` valid, `1,949` daily weather records `2019-09-01`..`2024-12-31`, source `Open-Meteo ERA5`, `available_at=NULL`)

---

## 4. Local Startup & Testing (Windows PowerShell)

### Start PostgreSQL, Auth Service, and Observation Service
```powershell
# 1. Start PostgreSQL container
docker compose up -d postgres

# 2. Load environment variables in each terminal
Get-Content .env | ForEach-Object {
    if ($_ -match '^([^#=]+)=(.*)$') {
        [Environment]::SetEnvironmentVariable($matches[1].Trim(), $matches[2].Trim(), 'Process')
    }
}

# Terminal 1: Start Auth Service (port 8083)
cd backend\auth-service
.\mvnw.cmd spring-boot:run

# Terminal 2: Start Observation Service (port 8082)
cd backend\observation-service
.\mvnw.cmd spring-boot:run
```

### Run Automated Tests (Isolated `observation_test_db`)
```powershell
# Provision isolated PostGIS test database once (idempotent)
.\infrastructure\scripts\provision-observation-test-db.ps1

# Run full test suite
cd backend\observation-service
.\mvnw.cmd test
```

### Run End-to-End Smoke Test
With both services running (or let the script verify live endpoints):
```powershell
.\infrastructure\scripts\smoke-test-phase4.ps1
```

---

## 5. Quick Postman / Curl Workflow

1. **Authenticate via OAuth2 + PKCE** against `http://127.0.0.1:8083` (`olivesmart-dev-public`, `Send client credentials in body`, empty secret) as `ADMIN`.
2. **Grant Meknès study area to a user:**
   ```http
   PUT http://127.0.0.1:8083/api/v1/users/{userId}/areas/00000000-0000-4000-8000-000000000001
   Authorization: Bearer <admin_access_token>
   ```
3. **Read protected Observation APIs with that user's token:**
   ```http
   GET http://127.0.0.1:8082/api/v1/datasets
   GET http://127.0.0.1:8082/api/v1/datasets/190dd400-30df-4b78-b1aa-125c51d32c95/stats
   GET http://127.0.0.1:8082/api/v1/observations/map?datasetVersion=190dd400-30df-4b78-b1aa-125c51d32c95&year=2024&week=16&limit=2000
   ```
4. **Obtain a technical `dataset:read` token (`analysis-service-client` or `ml-service-client`):**
   ```http
   POST http://127.0.0.1:8083/oauth2/token
   Authorization: Basic <base64(analysis-service-client:OLIVE_AUTH_ANALYSIS_CLIENT_SECRET)>
   Content-Type: application/x-www-form-urlencoded

   grant_type=client_credentials&scope=dataset:read
   ```
5. **Query internal Analysis/ML data APIs:**
   ```http
   GET http://127.0.0.1:8082/internal/datasets/190dd400-30df-4b78-b1aa-125c51d32c95
   GET http://127.0.0.1:8082/internal/datasets/190dd400-30df-4b78-b1aa-125c51d32c95/observations?fromYear=2020&toYear=2021&limit=1000
   GET http://127.0.0.1:8082/internal/datasets/190dd400-30df-4b78-b1aa-125c51d32c95/weather
   Authorization: Bearer <dataset_read_token>
   ```
6. **Import a weather CSV as a granted `AGRONOME`:**
   ```http
   POST http://127.0.0.1:8082/api/v1/datasets/190dd400-30df-4b78-b1aa-125c51d32c95/weather-imports
   Authorization: Bearer <agronome_access_token>
   Content-Type: multipart/form-data
   # form fields: file=@weather_daily.csv, defaultSource=open-meteo-era5 (optional if CSV has source column)
   ```
