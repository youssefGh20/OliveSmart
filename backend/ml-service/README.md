# OliveSmart ML Service (Python / FastAPI)

Scientific V5 vegetation-anomaly inference microservice integrated with OliveSmart's Auth Service (`8083`), Observation Service (`8082`), Analysis Service (`8084`), and RabbitMQ (`5673`).

- **Port:** `8085` (`127.0.0.1`)
- **Inference Device:** CPU by default (`OLIVE_ML_DEVICE=cpu`), optional CUDA GPU (`OLIVE_ML_DEVICE=cuda`)
- **Worker Concurrency:** Single CPU worker (`prefetch_count=1`) with non-blocking lease heartbeat thread

---

## 1. Architecture Overview

- **Trusted Model Loader (`app/models/bundle.py`):** Verifies SHA-256 digests of all 10 V5 runtime artifacts against `data/ml/artifact_sha256.json`, recreates exact `DenseAE` and `LSTMAE` PyTorch modules (`eval()`, gradients disabled), loads `Isolation_Forest.joblib` and `One-Class_SVM.joblib` (`scikit-learn==1.6.1`), loads `XGBoost_sans_météo.json` and `XGBoost_+_météo.json` (first `62` boosting rounds matching `best_iteration=61`), loads full-precision thresholds from `thresholds.csv`, and computes a deterministic immutable `manifestChecksum`. Fails `/health` with `503` if any artifact is missing or tampered.
- **Model Registry API (`GET /internal/models`):** Protected by RS256 JWT validation against Auth Service JWKS (`aud=olivesmart-internal`, `token_kind=service`, `scope=model:read`). Exposes immutable V5 metadata only, never model weights.
- **Data Access (`app/clients/`):** Authenticates as `ml-service-client` (`client_credentials`, scopes `dataset:read run:execute`) and streams paginated observations and ERA5 daily weather via Observation Service internal APIs—never accesses Java databases directly.
- **Exact V5 Pipeline (`app/preprocessing/`, `app/inference/`):**
  - Aligns observations strictly by `sourcePixelId` against `seasonal_reference.npz` and `pixels.csv` (11,173 Meknès pixels).
  - Enforces non-ISO 52-week calendar (`January 1 + 7 * (week - 1)`), 6-week same-year masked windows (`>= 3` valid, valid target), and rolling 7/30/60/90-day ERA5 weather ending 1 day before target week start (zero future leakage).
  - Computes 7 detectors across 6 families (`XGBoost` variants combined via OR), 4 NDVI predictors (`persistence` strictly kept as predictor only), EPSG:32630 30 m spatial coherence (`>= 3` distinct neighbors in consensus), and 2-week sustained priority (`SUSTAINED_PRIORITY`, abstentions break the chain).
- **RabbitMQ Worker (`app/messaging/consumer.py`, `app/workers/processor.py`):** Consumes `analysis.requested.v1` from `ml.analysis.requested`, claims an exclusive execution lease (`POST /internal/runs/{id}/claim`), renews heartbeats in a dedicated thread, streams Java-checksum-compatible result batches (`PUT /internal/runs/{id}/batches/{batchId}`), and completes with verified counts and real MAE/RMSE/alert_rate metrics (`POST /internal/runs/{id}/complete`).

---

## 2. Artifact Extraction & Virtual Environment Setup (Windows PowerShell)

```powershell
# 1. Extract and SHA-256 verify all 26 V5 members into backend/ml-service/artifacts/v5
powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\extract-v5-artifacts.ps1

# 2. Create virtual environment and install CPU-compatible dependencies
python -m venv .\backend\ml-service\.venv
.\backend\ml-service\.venv\Scripts\python.exe -m pip install `
    --extra-index-url https://download.pytorch.org/whl/cpu `
    -r .\backend\ml-service\requirements.txt
```

---

## 3. Local Startup (Windows PowerShell)

Ensure PostgreSQL (`5434`), RabbitMQ (`5673`), `auth-service` (`8083`), `observation-service` (`8082`), and `analysis-service` (`8084`) are running:

```powershell
Get-Content .\.env | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*)$') {
        [System.Environment]::SetEnvironmentVariable($Matches[1].Trim(), $Matches[2].Trim(), 'Process')
    }
}
Set-Location .\backend\ml-service
.\.venv\Scripts\uvicorn.exe app.main:app --host 127.0.0.1 --port 8085
```

Health & metrics:
- `GET http://127.0.0.1:8085/health`
- `GET http://127.0.0.1:8085/metrics`
- `GET http://127.0.0.1:8085/internal/models` (requires `Bearer` service token with `aud=olivesmart-internal`, `token_kind=service`, `scope=model:read`)

---

## 4. Automated Tests & Scientific V5 Parity Verification

```powershell
Set-Location .\backend\ml-service
.\.venv\Scripts\pytest.exe -v

# Full 2024 V5 parity comparison against original exports (requires live Auth + Observation services)
.\.venv\Scripts\python.exe .\scripts\verify_v5_parity.py
```

---

## 5. Docker Usage

```powershell
docker build -t olivesmart-ml-service:v5 .\backend\ml-service
docker run --rm -p 127.0.0.1:8085:8085 `
  --env-file .\.env `
  -v "${PWD}\backend\ml-service\artifacts\v5:/app/artifacts/v5:ro" `
  -v "${PWD}\data\ml\artifact_sha256.json:/app/artifact_sha256.json:ro" `
  olivesmart-ml-service:v5
```

---

## 6. Integration Contract for Phase 7 — Alert Service

- **Trigger Event:** Subscribe to durable queue `alert.analysis.completed` bound to `olivesmart.events` with routing key `analysis.completed.v1` (produced by `analysis-service` only after all batches and counts are verified).
- **Fetch Priority Pixels:** Authenticate with `alert-service-client` (`OLIVE_AUTH_ALERT_CLIENT_SECRET`, scope `result:read`) and paginate `GET http://127.0.0.1:8084/internal/analyses/{runId}/priorities?priority=SUSTAINED_PRIORITY&limit=500`.
- **Scientific Interpretation:** Every returned pixel represents a 20 m × 20 m (`0.04 ha`) Sentinel-2 grid cell with sustained spatial consensus across `>= 3` of 6 detector families and `>= 3` neighbors within 30 m over two consecutive weeks. Alerts are exploratory vegetation-vigor anomalies and **not** verified field diagnoses.
