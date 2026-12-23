# OliveSmart Alert Service

Spring Boot microservice responsible for turning sustained-priority vegetation anomaly outputs from completed analyses into reviewable, auditable alerts.

- **Port:** `8086` (`127.0.0.1`)
- **Database:** dedicated PostgreSQL logical database `alert_db` (schema `olivesmart_alert`, role `olivesmart_alert`)
- **Automated Test Database:** isolated `alert_test_db`
- **Message Broker:** shared RabbitMQ (`127.0.0.1:5673`), durable queue `alert.analysis.completed`

> **Scientific Meaning:** An OliveSmart alert signals a sustained, spatially coherent vegetation anomaly (`SUSTAINED_PRIORITY`) that merits agronomic investigation—not an automatically confirmed field diagnosis. Alerts are never generated from abstentions, single-detector flags, ordinary non-sustained consensus positions, or the `persistence` NDVI prediction baseline. Each Sentinel-2 pixel represents a nominal `20 m × 20 m = 400 m² = 0.04 ha` cell; annual pixel-week counts must not be interpreted as unique geographical surface.

---

## 1. Responsibilities

1. **Reliable event consumption:** Consumes `analysis.completed.v1` events from `alert.analysis.completed` with manual RabbitMQ acknowledgements, durable inbox tracking, checkpointed pagination recovery, and dead-letter routing.
2. **Idempotent alert ingestion:** Pulls `SUSTAINED_PRIORITY` records page by page from Analysis Service (`GET /internal/analyses/{runId}/priorities`), deduplicates on `(run_id, pixel_id, week_start)`, and records `ALERT_CREATED` audit rows exclusively for newly inserted alerts.
3. **Alert consultation & filtering:** Exposes bounded keyset-paginated listing (`GET /api/v1/alerts`) and full detail + append-only review history (`GET /api/v1/alerts/{id}`).
4. **Agronomic review workflow:** Allows authorized `AGRONOME` users to qualify alerts (`PATCH /api/v1/alerts/{id}/review`) with optimistic locking (`expectedRevision`), strict field-inspection evidence validation for `CONFIRMED`, append-only review history, and atomic audit logging.
5. **Streaming CSV export:** Exports filtered alerts (`GET /api/v1/alerts/export`) via a JDBC streaming cursor without loading entire result sets into memory, neutralizing CSV formula injection (`=`, `+`, `-`, `@`, tab, CR).

---

## 2. Architecture & Dependencies

Layered package structure under `com.olivesmart.alert`:

- `config/` — `AlertProperties`, `AlertSecurityConfig`
- `controller/` — `AlertController` (`/api/v1/alerts`, `/api/v1/alerts/{id}`, `/api/v1/alerts/{id}/review`, `/api/v1/alerts/export`)
- `service/` — `AlertIngestionService` (inbox + checkpointed batch ingestion), `AlertService` (queries, optimistic-locked review transactions, streaming CSV export)
- `repository/` — Spring Data JPA repositories (`AlertRepository`, `AlertReviewRepository`, `AlertAuditRepository`, `InboxRepository`)
- `entity/` — JPA entities (`AlertEntity`, `AlertReviewEntity`, `AlertAuditEntity`, `InboxEntity`) and enums (`AlertSeverity`, `AlertStatus`, `ReviewVerdict`, `InboxStatus`)
- `dto/` & `mapper/` — immutable Java records and DTO mapping
- `security/` — `AlertJwtValidators`, `OliveJwtAuthenticationConverter`, `AreaAccessService`
- `client/` — `ServiceTokenProvider` (`client_credentials`), `HttpAuthAccessClient` (`GET /internal/access`), `HttpAnalysisPriorityClient` (`GET /internal/analyses/{id}/priorities`)
- `messaging/` — `RabbitConfig`, `AnalysisCompletedListener`
- `exception/` — `AlertExceptionHandler` (sanitized RFC-style JSON errors, no stack traces or secrets)

**Upstream dependencies (API-only, zero cross-database access):**
- **Auth Service (`8083`):** JWKS (`GET /oauth2/jwks`), OAuth2 token issuance (`POST /oauth2/token` as `alert-service-client` with scopes `result:read` and `access:read`), and live area authorization (`GET /internal/access?userId=...&areaId=...`).
- **Analysis Service (`8084`):** Sustained-priority pagination (`GET /internal/analyses/{runId}/priorities?priority=SUSTAINED_PRIORITY&limit=500&cursor=...`).

---

## 3. Database Schema (`V1__alert_schema.sql`)

Managed by Flyway with Hibernate `spring.jpa.hibernate.ddl-auto=validate`:

| Table | Purpose | Key Constraints / Indexes |
|---|---|---|
| `olivesmart_alert.alert` | Alert records generated from `SUSTAINED_PRIORITY` results | PK `id`, `UNIQUE (run_id, pixel_id, week_start)`, `CHECK (severity = 'PRIORITY')`, `CHECK (status IN ('OPEN','CONFIRMED','REJECTED','INDETERMINATE'))`, `CHECK (revision >= 0)`, composite keyset index `(area_id, week_start DESC, id DESC)` and `(area_id, status, week_start DESC, id DESC)` |
| `olivesmart_alert.alert_review` | Append-only agronomic review history | PK `id`, FK `alert_id -> alert(id)`, `CHECK (verdict IN ('CONFIRMED','REJECTED','INDETERMINATE'))`, index `(alert_id, created_at ASC, id ASC)` |
| `olivesmart_alert.alert_audit` | Append-only audit trail (`ALERT_CREATED`, `ALERT_REVIEWED`) | PK `id`, FK `alert_id -> alert(id)`, nullable `actor_id` (NULL for system ingestion), index `(alert_id, occurred_at ASC)` |
| `olivesmart_alert.inbox` | Durable event deduplication & pagination recovery checkpoint | PK `event_id`, `run_id`, `status IN ('PROCESSING','DONE')`, nullable `cursor`, `received_at` |

Cross-service identifiers (`run_id`, `area_id`, `pixel_id`, `reviewer_id`, `actor_id`) are stored as UUIDs with **no cross-database foreign keys**.

---

## 4. RabbitMQ Workflow & Idempotent Ingestion

- **Exchange:** `olivesmart.events` (topic, durable)
- **Dead-letter exchange:** `olivesmart.dlx` (direct, durable)
- **Queue:** `alert.analysis.completed` (durable, bound to `analysis.completed.v1`, DLQ `alert.analysis.completed.dlq`)
- **Listener settings:** `acknowledge-mode=manual`, `prefetch=1`, `default-requeue-rejected=false`

**Processing pipeline (`AnalysisCompletedListener` -> `AlertIngestionService`):**
1. Validate envelope (`eventId`, `eventType=analysis.completed.v1`, `payload.runId`, `payload.areaId`).
2. Inside a dedicated transaction, insert `(event_id, run_id, 'PROCESSING')` into `inbox` (`ON CONFLICT DO NOTHING`) and acquire a `FOR UPDATE` row lock on `inbox` so concurrent duplicate deliveries serialize cleanly.
3. If `inbox.status == DONE`, acknowledge and return immediately with zero database writes.
4. Resume from `inbox.cursor` (NULL on initial delivery, or the last committed `nextCursor` after a mid-pagination failure/restart).
5. Acquire a cached `alert-service-client` token (`result:read`) and fetch pages from `GET /internal/analyses/{runId}/priorities?priority=SUSTAINED_PRIORITY&limit=500`.
6. For each page, in one atomic transaction:
   - Filter defensively for `evaluable == true` and `priority == SUSTAINED_PRIORITY`.
   - Batch insert into `alert` using `ON CONFLICT (run_id, pixel_id, week_start) DO NOTHING RETURNING id`.
   - Insert `alert_audit` (`action = 'ALERT_CREATED'`, `actor_id = NULL`) **only** for the returned newly created alert IDs.
   - Save `nextCursor` into `inbox.cursor`.
7. After the final page (`nextCursor == null`), reconcile total persisted distinct alerts for `runId` against `payload.priorityCount` when provided by the producer. (The Phase 5/6 producer omits `priorityCount`; when null, reconciliation succeeds after full cursor exhaustion; when non-null, any mismatch fails before marking `DONE`.)
8. Mark `inbox.status = DONE`, clear `inbox.cursor = NULL`, and only then `channel.basicAck(...)`.
9. Retryable downstream errors (`5xx`, network timeouts) requeue up to `max-delivery-retries=3` (tracked via `x-death` / `x-retry-count`), after which the message is NACKed without requeue to `alert.analysis.completed.dlq`. Permanent errors (malformed JSON, non-COMPLETED analysis `409`/`404`) are rejected directly to the DLQ without creating alerts.

---

## 5. Authorization Rules

Public `/api/v1/alerts/**` endpoints enforce:
- Valid **RS256** JWT verified against Auth Service JWKS (`GET /oauth2/jwks`).
- Strict issuer (`iss`), audience (`aud = olivesmart-api`), `token_kind = user`, and timestamp validation. ID tokens and technical service tokens (`token_kind = service`) are rejected with `401`.
- Live study-area authorization via `GET /internal/access?userId={sub}&areaId={areaId}` using `alert-service-client` (`access:read`).
  - `ADMIN`, `AGRONOME`, and `LECTEUR` can read/export alerts **only** for study areas they have an active grant for.
  - `ADMIN` does **not** bypass study-area grants.
  - Only `AGRONOME` with an active area grant can call `PATCH /api/v1/alerts/{id}/review`.
  - `LECTEUR` is strictly read-only (`403` on review).
  - Revoked grants or disabled accounts are rejected immediately (`403`).
  - If Auth Service is unreachable, Alert Service **fails closed** with `503 Service Unavailable`.
  - Reviewer identity is always extracted from JWT `sub`—never from request bodies or headers.

---

## 6. Review Lifecycle

- Alerts start in `status = OPEN`, `severity = PRIORITY`, `revision = 0`.
- Valid review verdicts: `CONFIRMED`, `REJECTED`, `INDETERMINATE` (`OPEN` is rejected with `422 Unprocessable Entity`).
- `comment` must be non-blank with at least 5 meaningful characters (max 2,000).
- `verdict = CONFIRMED` strictly requires both `inspectedAt` and a non-blank `evidenceRef`.
- `inspectedAt` cannot be in the future and cannot predate the alert's `weekStart` (`422`).
- `expectedRevision` is mandatory and checked with an atomic conditional update (`UPDATE alert SET status = ?, revision = revision + 1 WHERE id = ? AND revision = ?`). Any mismatch returns `409 Conflict`.
- On success, alert update, append-only `alert_review` insert, and `ALERT_REVIEWED` `alert_audit` insert commit in a single transaction. Re-reviewing an alert appends a new review row and increments `revision` without modifying or deleting prior reviews.

---

## 7. Environment Variables

Defined in `.env.example` (never commit real secrets):

| Variable | Default / Example | Purpose |
|---|---|---|
| `OLIVE_ALERT_DB_PASSWORD` | *(secret)* | Password for `olivesmart_alert` PostgreSQL role |
| `OLIVE_AUTH_ALERT_CLIENT_SECRET` | *(secret)* | OAuth2 `client_credentials` secret for `alert-service-client` (`result:read access:read`) |
| `OLIVE_AUTH_ISSUER` | `http://127.0.0.1:8083` | Auth Service base URL & expected JWT `iss` |
| `OLIVE_AUTH_JWKS_URI` | `http://127.0.0.1:8083/oauth2/jwks` | Auth Service JWKS endpoint |
| `OLIVE_ANALYSIS_BASE_URL` | `http://127.0.0.1:8084` | Analysis Service internal base URL |
| `OLIVE_ALERT_BASE_URL` | `http://127.0.0.1:8086` | Alert Service local base URL |
| `OLIVE_RABBIT_HOST` | `127.0.0.1` | RabbitMQ host |
| `OLIVE_RABBIT_PORT` | `5673` | RabbitMQ AMQP port |
| `OLIVE_RABBIT_USER` | `olivesmart` | RabbitMQ username |
| `OLIVE_RABBIT_PASSWORD` | *(secret)* | RabbitMQ password |
| `OLIVE_MESSAGING_ENABLED` | `true` | Enable/disable RabbitMQ listener container |

---

## 8. Running Locally (Windows PowerShell)

### Step 1 — Ensure PostgreSQL & RabbitMQ are running (never run `docker compose down -v`)
```powershell
docker compose up -d postgres rabbitmq
```

### Step 2 — Provision `alert_db` and `alert_test_db` (idempotent)
```powershell
powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\provision-alert-db.ps1
```

### Step 3 — Load `.env` and start Auth, Analysis, and Alert services
```powershell
Get-Content .\.env | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)$') {
        [Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
    }
}
$env:OLIVE_AUTH_KEYSTORE_PATH = (Resolve-Path '.\secrets\auth-jwt.p12').Path

# Start alert-service (after auth-service on 8083 and analysis-service on 8084 are UP)
Set-Location .\backend\alert-service
.\mvnw.cmd spring-boot:run
```

### Run automated integration tests (against isolated `alert_test_db`)
```powershell
Set-Location .\backend\alert-service
.\mvnw.cmd -o test
```

### Run reusable Phase 7 smoke check
```powershell
powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\smoke-test-phase7.ps1
```

---

## 9. Docker Startup

Build standalone image or launch via the optional `alert` Compose profile (preserves existing `postgres_data` and `rabbitmq_data` volumes):

```powershell
# Build image
docker build -t olivesmart-alert-service:latest .\backend\alert-service

# Or run via optional Compose profile (requires auth-service on 8083 & analysis-service on 8084)
docker compose --profile alert up -d --build alert-service
```

Health check: `GET http://127.0.0.1:8086/actuator/health` -> `{"status":"UP"}`.

---

## 10. API & Postman Examples

Authenticate in Postman using **OAuth 2.0 Authorization Code with PKCE** against Auth Service (`http://127.0.0.1:8083/oauth2/authorize`, `http://127.0.0.1:8083/oauth2/token`, client `olivesmart-dev-public`, scopes `openid profile email olivesmart.read olivesmart.write`), then attach the resulting **access token** (never the ID token) as `Authorization: Bearer <access_token>`.

### List alerts (keyset pagination)
```http
GET http://127.0.0.1:8086/api/v1/alerts?areaId=00000000-0000-4000-8000-000000000001&status=OPEN&from=2024-04-15&to=2024-04-15&limit=50
Authorization: Bearer <USER_ACCESS_TOKEN>
```

### Alert details + review history
```http
GET http://127.0.0.1:8086/api/v1/alerts/<ALERT_UUID>
Authorization: Bearer <USER_ACCESS_TOKEN>
```

### Review alert (`AGRONOME` with area grant only)
```http
PATCH http://127.0.0.1:8086/api/v1/alerts/<ALERT_UUID>/review
Authorization: Bearer <AGRONOME_ACCESS_TOKEN>
Content-Type: application/json

{
  "verdict": "CONFIRMED",
  "inspectedAt": "2024-04-18",
  "comment": "Inspection terrain réalisée : stress hydrique observé sur la parcelle.",
  "evidenceRef": "inspection-001",
  "expectedRevision": 0
}
```

### Streaming CSV export
```http
GET http://127.0.0.1:8086/api/v1/alerts/export?areaId=00000000-0000-4000-8000-000000000001&from=2024-04-15&to=2024-04-15
Authorization: Bearer <USER_ACCESS_TOKEN>
```

---

## 11. Known Limitations

- **No public API Gateway yet:** Bound strictly to `127.0.0.1:8086` for local development; external routing, rate limiting, and TLS termination will be added in the Gateway phase.
- **No external notification channels yet:** Email/SMS/webhook alert dispatching is intentionally deferred beyond Phase 7.
- **Producer `priorityCount` compatibility:** The Phase 5/6 `analysis.completed.v1` event payload does not include `priorityCount`; Alert Service reconciles strictly whenever `priorityCount` is supplied and falls back to full cursor-exhaustion ingestion when omitted, avoiding breaking changes to the existing producer or purging queued events.
- **No real field-inspection labels yet:** Real V5 alerts in `alert_db` remain in their authentic `OPEN` state (`revision=0`, zero synthetic confirmations). Review transitions are validated exclusively against isolated test fixtures in `alert_test_db`.
