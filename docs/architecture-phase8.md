# OliveSmart — Phase 8 Architecture & Frontend Integration Contract

## 1. System Architecture Diagram

```mermaid
flowchart LR
    FE["Future React + Leaflet Frontend<br/>http://localhost:5173"]
    GW["API Gateway<br/>:8080 (Public Entry Point)<br/>RS256 JWT · CORS · Rate Limit · lb://"]
    CFG["Config Server<br/>:8888 (Git-Backed · Private)"]
    EUR["Eureka Discovery<br/>:8761 (Private Registry)"]

    AUTH["Auth Service :8083<br/>OAuth2/OIDC · RBAC · Grants"]
    OBS["Observation Service :8082<br/>Sentinel-2 · Weather · GeoJSON"]
    ANA["Analysis Service :8084<br/>Runs · Leases · Results"]
    ALRT["Alert Service :8086<br/>Sustained Priority Alerts · Reviews"]
    ML["Python ML Service :8085<br/>FastAPI · V5 Models (Private)"]

    PG[("PostgreSQL + PostGIS :5432 / :5434<br/>auth_db · observation_db · analysis_db · alert_db")]
    RMQ[["RabbitMQ :5672 / :5673<br/>olivesmart.events"]]

    FE -->|"HTTPS/HTTP + PKCE + Bearer JWT"| GW

    GW -->|"lb://auth-service"| AUTH
    GW -->|"lb://observation-service"| OBS
    GW -->|"lb://analysis-service"| ANA
    GW -->|"lb://alert-service"| ALRT

    GW -.->|"Fetch Config"| CFG
    AUTH -.->|"Fetch Config"| CFG
    OBS -.->|"Fetch Config"| CFG
    ANA -.->|"Fetch Config"| CFG
    ALRT -.->|"Fetch Config"| CFG
    EUR -.->|"Optional Config"| CFG

    GW -.->|"Discover Services"| EUR
    AUTH -.->|"Register + Heartbeat"| EUR
    OBS -.->|"Register + Heartbeat"| EUR
    ANA -.->|"Register + Heartbeat"| EUR
    ALRT -.->|"Register + Heartbeat"| EUR

    OBS -->|"GET /internal/access"| AUTH
    ANA -->|"GET /internal/access"| AUTH
    ALRT -->|"GET /internal/access"| AUTH
    AUTH -->|"GET /internal/areas/{id}"| OBS
    ANA -->|"GET /internal/datasets/{id}"| OBS
    ANA -->|"GET /internal/models"| ML
    ALRT -->|"GET /internal/analyses/{id}/priorities"| ANA
    ML -->|"GET /internal/datasets/**"| OBS
    ML -->|"POST/PUT /internal/runs/**"| ANA

    OBS -->|"dataset.imported.v1"| RMQ
    RMQ -->|"analysis.dataset.imported"| ANA
    ANA -->|"analysis.requested.v1"| RMQ
    RMQ -->|"ml.analysis.requested"| ML
    ANA -->|"analysis.completed.v1"| RMQ
    RMQ -->|"alert.analysis.completed"| ALRT

    AUTH --- PG
    OBS --- PG
    ANA --- PG
    ALRT --- PG
```

---

## 2. Service Inventory & Ports

| Service | Container / Eureka Name | Internal Port | Host Dev Port | Database |
|---|---|---:|---:|---|
| API Gateway | `api-gateway` | `8080` | `8080` | None |
| Observation Service | `observation-service` | `8082` | `8082` | `observation_db` |
| Auth Service | `auth-service` | `8083` | `8083` | `auth_db` |
| Analysis Service | `analysis-service` | `8084` | `8084` | `analysis_db` |
| Python ML Service | `ml-service` | `8085` | `8085` (private) | None |
| Alert Service | `alert-service` | `8086` | `8086` | `alert_db` |
| Eureka Discovery Server | `discovery-server` | `8761` | `8761` (loopback) | None |
| Spring Cloud Config Server | `config-server` | `8888` | `8888` (private) | None (Git-backed) |
| PostgreSQL + PostGIS | `postgres` | `5432` | `5434` (loopback) | 4 isolated logical DBs |
| RabbitMQ | `rabbitmq` | `5672` / `15672` | `5673` / `15673` | Persistent broker volume |

---

## 3. Frontend Integration Contract (Phase 9 Preparation)

- **API Base URL:** `http://localhost:8080`
- **Allowed Frontend Origin:** `http://localhost:5173` (configurable via `OLIVE_AUTH_CORS_ALLOWED_ORIGINS`)
- **Authentication Flow:** OAuth 2.0 Authorization Code + PKCE (`S256`) using `olivesmart-dev-public` (for SPA development) or `olivesmart-bff` (for confidential BFF with refresh-token rotation):
  - Discovery: `GET http://localhost:8080/.well-known/openid-configuration`
  - Authorize: `GET http://localhost:8080/oauth2/authorize`
  - Token: `POST http://localhost:8080/oauth2/token`
  - Logout: `GET/POST http://localhost:8080/connect/logout`
  - Never store refresh tokens in `localStorage`. Always attach the **access token** (never the ID token) as `Authorization: Bearer <access_token>`.
- **Required Request Headers:**
  - `Authorization: Bearer <access_token>` on all `/api/v1/**` calls
  - `Idempotency-Key: <unique-key>` on `POST /api/v1/analyses`
  - Optional `X-Correlation-Id` (echoed back in response headers for end-to-end tracing)
- **Primary Business Endpoints via `http://localhost:8080`:**
  - Identity & Admin: `GET /api/v1/me`, `/api/v1/users/**`
  - Geography & Datasets: `GET /api/v1/areas`, `GET /api/v1/datasets`, `GET /api/v1/datasets/{id}/stats`, `GET /api/v1/observations/map`, `GET /api/v1/pixels/{id}/series`, `POST /api/v1/imports`, `POST /api/v1/datasets/{id}/weather-imports`
  - Analyses & Models: `GET /api/v1/models`, `POST /api/v1/analyses`, `GET /api/v1/analyses`, `GET /api/v1/analyses/{id}`, `GET /api/v1/analyses/{id}/map`, `GET /api/v1/analyses/{id}/pixels/{pixelId}`, `GET /api/v1/analyses/{id}/metrics`, `GET /api/v1/analyses/{id}/export`
  - Alerts & Qualification: `GET /api/v1/alerts`, `GET /api/v1/alerts/{id}`, `PATCH /api/v1/alerts/{id}/review`, `GET /api/v1/alerts/export`
