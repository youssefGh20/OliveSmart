# How to Run OliveSmart (Windows PowerShell)

A quick, step-by-step reference to start, test, and stop the full **OliveSmart** platform locally (Docker PostgreSQL/RabbitMQ + 8 backend microservices + React frontend).

---

## 1. Prerequisites

Before starting, make sure:

1. **Docker Desktop** is open and running.
2. **`.env`** exists in the project root (`C:\Users\LENOVO\Desktop\OliveSmart\.env`) with your local credentials.
3. **Java 21+**, **Node.js 20+**, and the Python virtual environment (`backend\ml-service\.venv`) are available.

> **Important:** Never run `docker compose down -v`. That deletes the PostgreSQL volumes and wipes the 2.9M satellite observations, weather records, V5 analysis results, users, and alerts.

---

## 2. Quick Start (2 Terminals)

### Terminal 1 — Start the entire Backend (Docker + all 8 services)

From the project root (`C:\Users\LENOVO\Desktop\OliveSmart`):

```powershell
powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\start-backend.ps1
```

This single script automatically:
- Starts Docker **PostgreSQL** (`5434`) and **RabbitMQ** (`5673` / UI `15673`) without resetting volumes.
- Syncs `config-repo/` into the local Git config repository.
- Starts all 8 services in dependency order with low-RAM JVM settings (~1.8 GB total):
  1. `config-server` (`8888`)
  2. `discovery-server` (`8761`)
  3. `auth-service` (`8083`)
  4. `observation-service` (`8082`)
  5. `analysis-service` (`8084`)
  6. `alert-service` (`8086`)
  7. `ml-service` (`8085`, Python/FastAPI)
  8. `api-gateway` (`8080`)
- Waits until every service reports `UP` and registers with Eureka.

**Useful optional flags:**
- After editing any Java source file, rebuild JARs before starting:
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\start-backend.ps1 -Rebuild
  ```
- To save extra RAM when you don't need live ML job execution via RabbitMQ:
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\start-backend.ps1 -DisableMlWorker
  ```

---

### Terminal 2 — Start the Frontend (React + Vite)

```powershell
cd frontend
```

Install dependencies (first time only, or after `package.json` changes):

```powershell
npm install
```

Start the dev server:

```powershell
npm run dev
```

Open **`http://localhost:5173/`** in your browser.

---

## 3. Logging In & Roles

1. Open **`http://localhost:5173/`** and click **Se connecter**.
2. Sign in on the Auth Service login page (proxied through `http://localhost:8080/login`):
   - **Bootstrap Admin credentials:** see `OLIVE_AUTH_BOOTSTRAP_ADMIN_EMAIL` and `OLIVE_AUTH_BOOTSTRAP_ADMIN_PASSWORD` in your local `.env` file.
   - **Other accounts (`AGRONOME`, `LECTEUR`):** created from the **Utilisateurs** page while logged in as `ADMIN`.

### Role summary
- **`ADMIN`**: Manages users, roles, and study-area grants under **Utilisateurs**. Does **not** bypass study-area grants — must be granted an area to read its agricultural data.
- **`AGRONOME`** *(with Meknès grant)*: Views Dashboard, Map, Datasets, Analyses, Model Comparison, Alerts; can import satellite/weather datasets, launch new V5 analyses, export CSVs, and qualify alerts (`CONFIRMED` / `REJECTED` / `INDETERMINATE`).
- **`LECTEUR`** *(with Meknès grant)*: Read-only access to authorized areas (Dashboard, Map, Datasets, Analyses, Model Comparison, Alerts, CSV exports).

---

## 4. Stopping Everything Cleanly

1. **Frontend:** press `Ctrl + C` in Terminal 2.
2. **All 8 backend services:** from the project root, run:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\stop-backend.ps1
   ```
3. **Docker containers (optional, preserves all data):**
   ```powershell
   docker compose stop
   ```

---

## 5. Ports & URLs Cheat Sheet

| Component | URL | Notes |
|---|---|---|
| **Frontend (React)** | `http://localhost:5173` | Always enter the app here |
| **API Gateway** | `http://localhost:8080` | Single public backend entry point & OAuth2 issuer |
| **Eureka Dashboard** | `http://127.0.0.1:8761` | Credentials: `OLIVE_EUREKA_USER` / `OLIVE_EUREKA_PASSWORD` in `.env` |
| **Config Server** | `http://127.0.0.1:8888` | Git-backed (`infrastructure/config-repo-git`) |
| **Auth Service** | `http://127.0.0.1:8083` | Internal behind Gateway |
| **Observation Service** | `http://127.0.0.1:8082` | Internal behind Gateway |
| **Analysis Service** | `http://127.0.0.1:8084` | Internal behind Gateway |
| **ML Service (FastAPI)** | `http://127.0.0.1:8085` | Internal (`/health`, `/internal/models`) |
| **Alert Service** | `http://127.0.0.1:8086` | Internal behind Gateway |
| **RabbitMQ Management** | `http://127.0.0.1:15673` | Credentials: `OLIVE_RABBIT_USER` / `OLIVE_RABBIT_PASSWORD` in `.env` |
| **PostgreSQL + PostGIS** | `127.0.0.1:5434` | Databases: `observation_db`, `auth_db`, `analysis_db`, `alert_db` |

---

## 6. Reference IDs (Loaded Meknès V5 Data)

| Resource | UUID | Details |
|---|---|---|
| **Meknès Study Area** | `00000000-0000-4000-8000-000000000001` | 11,173 pixels (20 × 20 m) |
| **Original Sentinel-2 Dataset** | `190dd400-30df-4b78-b1aa-125c51d32c95` | 2020–2024, 2,904,979 obs, 0 weather days |
| **Weather-Enriched Dataset (use for V5)** | `1fbe60a3-1301-45be-8da6-b7ada8743f0b` | 2020–2024, 2,904,979 obs + 1,949 ERA5 weather days |
| **Completed V5 Analysis Run** | `15fd37c0-49e2-4ad6-bfd2-62b9e02287c0` | 2024 weeks 6–52, 17,820 sustained-priority alerts (2,926 in Week 16) |

---

## 7. Running Automated Tests

### Backend Java services (offline Maven)
Run from any service folder (`backend\auth-service`, `backend\observation-service`, `backend\analysis-service`, `backend\alert-service`, `backend\config-server`, `backend\discovery-server`, `backend\api-gateway`):

```powershell
.\mvnw.cmd -o test
```

### Python ML Service
```powershell
cd backend\ml-service
.\.venv\Scripts\pytest.exe
```

### Frontend (TypeScript + Vitest)
```powershell
cd frontend
npm run typecheck
npm test
```

---

## 8. Troubleshooting

- **Check service logs:** All backend logs are written to `logs\<service-name>.out.log` and `logs\<service-name>.err.log`.
- **Modified a file in `config-repo/`?** Re-sync the local Git config repo before restarting services:
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\init-config-repo.ps1
  ```
- **Modified Java code and want to restart?** Stop first, then rebuild and start:
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\start-backend.ps1 -Rebuild
  ```
- **Port already in use?** Run `stop-backend.ps1`, or check lingering processes with:
  ```powershell
  netstat -ano | findstr ":8080 :8082 :8083 :8084 :8085 :8086 :8761 :8888"
  ```
- **Login `403` after a backend restart:** Close any stale `/login` browser tab and start fresh from `http://localhost:5173/` so the browser receives a new session cookie and CSRF token.
