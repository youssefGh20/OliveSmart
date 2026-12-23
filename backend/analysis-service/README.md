# OliveSmart Analysis Service

Microservice responsible for analysis orchestration, scientific model manifest pinning, asynchronous RabbitMQ messaging, exclusive worker lease execution, result batch ingestion, GeoJSON visualization, streaming CSV exports, and internal priority delivery for Alert Service.

- **Local port:** `8084` (`127.0.0.1`)
- **Base package:** `com.olivesmart.analysis`
- **Database:** PostgreSQL `analysis_db`, schema `olivesmart_analysis`, dedicated login `olivesmart_analysis` (strictly isolated from `observation_db` and `auth_db`)
- **Message broker:** RabbitMQ (`127.0.0.1:5673`, management UI `http://127.0.0.1:15673`)

---

## 1. Architecture Overview

- **Public Human APIs (`/api/v1/**`):** Protected by RS256 JWT validation against `auth-service` JWKS (`aud=olivesmart-api`, `token_kind=user`, ID tokens rejected) + live study-area authorization via `GET /internal/access?userId=...&areaId=...` (`ADMIN` does not bypass study-area grants; fails closed with `503` if Auth Service is unreachable).
- **Internal Service APIs (`/internal/**`):** Protected by RS256 JWT validation (`aud=olivesmart-internal`, `token_kind=service`) with least-privilege scopes:
  - `run:execute` (`ml-service-client`): worker lease claim, heartbeat, checksummed batch submission, completion, failure.
  - `result:read` (`alert-service-client`): paginated priority results for `COMPLETED` runs.
- **Transactional Outbox & Inbox:**
  - Every state transition (`QUEUED`, `COMPLETED`, `FAILED`) writes to `outbox_event` inside the same database transaction.
  - `AnalysisOutboxPublisher` publishes to RabbitMQ using publisher confirmations and `mandatory=true` returns, retaining rows with incremented `retry_count` on broker failure.
  - `DatasetImportedListener` consumes `dataset.imported.v1` idempotently via `inbox_event` to update `dataset_catalog` (never auto-launches analyses).
- **Attempt Isolation:**
  - `pixel_week_result`, `model_score`, `prediction`, `metric`, and `result_batch` are scoped to `attempt_id`.
  - Only `COMPLETED` runs set `analysis_run.active_attempt_id = attemptId`, guaranteeing failed or abandoned attempts never leak partial data.
- **Scientific V5 Readiness:**
  - Anomaly detector scores (`model_score`) and NDVI predictions (`prediction`) are strictly separated.
  - `persistence` is enforced as a predictor only and rejected if submitted as an anomaly detector.
  - Non-ISO 52-week calendar (`January 1 + 7 * (week - 1)`, weeks `1..52`) is enforced in both Java validation and PostgreSQL `CHECK` constraints.
  - Abstention (`evaluable=false`) preserves `NULL` values and never coerces missing measurements to zero.
  - No ML models or fabricated results exist in Java; `GET /api/v1/models` proxies `GET /internal/models` from the future Python ML Service and returns `503 Service Unavailable` while it is offline.

---

## 2. Database Provisioning & Migrations

Provision the dedicated `analysis_db`, `analysis_test_db`, `olivesmart_analysis` role, and schema idempotently (does **not** touch `observation_db` or `auth_db`):

```powershell
powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\provision-analysis-db.ps1
```

Flyway migration `V1__analysis_schema.sql` creates:
`model_manifest_metadata`, `analysis_run`, `run_attempt` (with partial unique index `run_attempt_one_active_uk` enforcing one active lease per run), `result_batch`, `pixel_week_result`, `model_score`, `prediction`, `metric`, `dataset_catalog`, `inbox_event`, and `outbox_event`.

---

## 3. RabbitMQ Topology & Event Contracts

- **Topic Exchange:** `olivesmart.events` (durable)
- **Dead-Letter Exchange:** `olivesmart.dlx` (durable direct)

| Routing Key / Event Type | Producer | Consumer | Durable Queue | DLQ |
|---|---|---|---|---|
| `dataset.imported.v1` | `observation-service` | `analysis-service` | `analysis.dataset.imported` | `analysis.dataset.imported.dlq` |
| `analysis.requested.v1` | `analysis-service` | `ml-service` (Phase 6) | `ml.analysis.requested` | `ml.analysis.requested.dlq` |
| `analysis.completed.v1` | `analysis-service` | `alert-service` (future) | `alert.analysis.completed` | `alert.analysis.completed.dlq` |
| `analysis.failed.v1` | `analysis-service` | Operations / monitoring | `ops.analysis.failed` | `ops.analysis.failed.dlq` |

### Standard Event Envelope

```json
{
  "eventId": "UUID",
  "eventType": "analysis.requested.v1",
  "schemaVersion": "1.0",
  "occurredAt": "2026-12-22T14:30:00Z",
  "correlationId": "run-uuid",
  "producer": "analysis-service",
  "payload": {}
}
```

---

## 4. REST API Inventory

### Public Human Endpoints (`aud=olivesmart-api`, `token_kind=user`)

| Method | Path | Role & Permission | Description |
|---|---|---|---|
| `POST` | `/api/v1/analyses` | `AGRONOME` + area grant + `Idempotency-Key` | Validates dataset/model/weather/history, pins manifest, creates `QUEUED` run + outbox event (`202 Accepted`) |
| `GET` | `/api/v1/analyses` | `ADMIN`/`AGRONOME`/`LECTEUR` + area grant | Paginated list filtered to user's authorized study areas |
| `GET` | `/api/v1/analyses/{id}` | `ADMIN`/`AGRONOME`/`LECTEUR` + area grant | Run status, progress, pinned manifest checksum, errors |
| `GET` | `/api/v1/analyses/{id}/map` | `ADMIN`/`AGRONOME`/`LECTEUR` + area grant | GeoJSON FeatureCollection for `COMPLETED` runs (`year`, `week`, optional `bbox`, `cursor`, `limit`) |
| `GET` | `/api/v1/analyses/{id}/pixels/{pixelId}` | `ADMIN`/`AGRONOME`/`LECTEUR` + area grant | Pixel timeline with separate detector `scores` and NDVI `predictions` (`COMPLETED` only) |
| `GET` | `/api/v1/analyses/{id}/metrics` | `ADMIN`/`AGRONOME`/`LECTEUR` + area grant | Evaluation metrics (`COMPLETED` only) |
| `GET` | `/api/v1/analyses/{id}/export` | `ADMIN`/`AGRONOME`/`LECTEUR` + area grant | Streaming CSV export via PostgreSQL server cursor (`COMPLETED` only) |
| `GET` | `/api/v1/models` | `ADMIN`/`AGRONOME`/`LECTEUR` | Proxies ML Service `GET /internal/models` (`503` if offline) |

### Internal Service Endpoints (`aud=olivesmart-internal`, `token_kind=service`)

| Method | Path | Required Scope | Description |
|---|---|---|---|
| `POST` | `/internal/runs/{id}/claim` | `run:execute` | Claims exclusive execution lease (rejects concurrent claim with `409`; supports expired lease takeover up to `maxAttempts`) |
| `POST` | `/internal/runs/{id}/heartbeat` | `run:execute` | Extends active lease and updates progress (`0..100`) |
| `PUT` | `/internal/runs/{id}/batches/{batchId}` | `run:execute` | Verifies canonical SHA-256 checksum, deduplicates retries, rejects conflicting batch content (`409`), stores batch transactionally |
| `POST` | `/internal/runs/{id}/complete` | `run:execute` | Verifies expected batch & record counts, stores metrics, sets `active_attempt_id`, transitions `COMPLETED`, enqueues `analysis.completed.v1` |
| `POST` | `/internal/runs/{id}/fail` | `run:execute` | Marks attempt `FAILED`; re-queues (`QUEUED`) if retryable & attempts remain, else `FAILED` + `analysis.failed.v1` |
| `GET` | `/internal/analyses/{id}/priorities` | `result:read` | Keyset-paginated priority items for `COMPLETED` runs |

---

## 5. Local Startup (Windows PowerShell)

Ensure PostgreSQL (`127.0.0.1:5434`), RabbitMQ (`127.0.0.1:5673`), `auth-service` (`8083`), and `observation-service` (`8082`) are running, then from the repository root:

```powershell
Get-Content .\.env | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)$') {
        [System.Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
    }
}
Set-Location .\backend\analysis-service
$env:MAVEN_OPTS = '-Xms64m -Xmx384m -XX:+UseSerialGC -XX:TieredStopAtLevel=1'
.\mvnw.cmd spring-boot:run
```

Verify health: `GET http://127.0.0.1:8084/actuator/health` -> `{"status":"UP"}`.

---

## 6. Running Automated Tests

```powershell
Get-Content .\.env | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)$') {
        [System.Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
    }
}
Set-Location .\backend\analysis-service
$env:MAVEN_OPTS = '-Xms64m -Xmx384m -XX:+UseSerialGC -XX:TieredStopAtLevel=1'
.\mvnw.cmd test
```

Tests run exclusively against `analysis_test_db` and isolated `olivesmart.test.*` RabbitMQ queues.

---

## 7. Phase 6 (Python ML Service) Canonical Batch Checksum Contract

When submitting `PUT /internal/runs/{id}/batches/{batchId}`, compute lowercase SHA-256 over UTF-8 text where records are sorted by `(str(pixelId), year, week)`, `scores` sorted by `modelId`, and `predictions` sorted by `predictorId`. Each record line is:

```text
{pixelId}|{year}|{week}|{weekStart}|{lon:.6f}|{lat:.6f}|{evaluable}|{abstentionReason}|{consensus}|{priority}|S[{modelId}:{score:.6f}:{threshold:.6f}:{flagged},...]|P[{predictorId}:{ndviPredicted:.6f}:{ndviObserved:.6f},...]\n
```

Null fields are encoded literally as `null`. Booleans are lowercase (`true`/`false`).
