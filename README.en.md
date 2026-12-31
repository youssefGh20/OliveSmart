# OliveSmart

*Track olive canopy vigor, spot unusual declines and plan field visits.*

**EMSI Morocco · Project OLV-4 · Microservices and deep learning · 2026–2027**

[Français](README.md) · English

## Overview

Where should an agronomist start a field inspection? OliveSmart compares each Sentinel-2 pixel with its own seasonal history. The map shows where vegetation has changed, which detectors flagged the change and where the agronomist can record a field assessment.

The study covers **11,173 pixels** on a nominal 20 m × 20 m grid near Meknès, Morocco, from 2020 to 2024. Of 2,904,979 weekly observations, 2,128,814 passed quality checks. The demo replays this historical dataset.

## Why OliveSmart?

### Follow individual pixels

An orchard-wide average can hide a local decline. Select a pixel to inspect its time series and four spectral indices, NDVI, NDRE, NDWI and SAVI.

### Account for clouds and seasons

Each window spans six weeks. The system abstains if the target observation is missing or fewer than three weeks are valid. Invalid measurements appear as gaps in the time series.

### Prioritize field visits

Seven detectors cast six family votes. The two XGBoost variants share one vote. A pixel needs at least three votes and at least three neighboring pixels in consensus within 30 m. Meeting both conditions for two consecutive weeks gives it **sustained priority**. An abstention breaks the sequence.

### Trace every alert

An alert records its pixel, week and analysis run. An agronomist can confirm, reject or mark it as inconclusive. Confirmation requires an inspection date, an evidence reference and a comment.

### Run analyses in the background

The browser receives a tracking ID. RabbitMQ delivers the request to the Python service, which returns results in batches. Users can leave the page and check the run later under **Analyses**.

## Technologies

![Java 21](https://img.shields.io/badge/Java_21-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![Python](https://img.shields.io/badge/Python-3776AB?style=for-the-badge&logo=python&logoColor=white)
![FastAPI](https://img.shields.io/badge/FastAPI-009688?style=for-the-badge&logo=fastapi&logoColor=white)
![PyTorch](https://img.shields.io/badge/PyTorch-EE4C2C?style=for-the-badge&logo=pytorch&logoColor=white)
![scikit-learn](https://img.shields.io/badge/scikit--learn-F7931E?style=for-the-badge&logo=scikitlearn&logoColor=white)
![XGBoost](https://img.shields.io/badge/XGBoost-30556C?style=for-the-badge)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-4169E1?style=for-the-badge&logo=postgresql&logoColor=white)
![RabbitMQ](https://img.shields.io/badge/RabbitMQ-FF6600?style=for-the-badge&logo=rabbitmq&logoColor=white)
![React](https://img.shields.io/badge/React-20232A?style=for-the-badge&logo=react&logoColor=white)
![TypeScript](https://img.shields.io/badge/TypeScript-3178C6?style=for-the-badge&logo=typescript&logoColor=white)
![Leaflet](https://img.shields.io/badge/Leaflet-199900?style=for-the-badge&logo=leaflet&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-2496ED?style=for-the-badge&logo=docker&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-C71A36?style=for-the-badge&logo=apachemaven&logoColor=white)
![Jenkins](https://img.shields.io/badge/Jenkins-D24939?style=for-the-badge&logo=jenkins&logoColor=white)
![SonarQube](https://img.shields.io/badge/SonarQube-4E9BCD?style=for-the-badge&logo=sonarqubeserver&logoColor=white)

## Software architecture

![OliveSmart services, API gateway, PostgreSQL databases and RabbitMQ message flows](docs/olivesmart/figures/architecture.png)

| Component | Port | Role |
| --- | --- | --- |
| `api-gateway` | 8080 | Routes requests from React and enforces access controls. |
| `auth-service` | 8083 | Manages accounts, roles, tokens and access to study areas. |
| `observation-service` | 8082 | Imports and versions satellite and weather data and serves maps and statistics. |
| `analysis-service` | 8084 | Schedules runs and stores detector scores, forecasts and metrics. |
| `ml-service` | 8085 | Runs V5 models in Python and computes consensus. |
| `alert-service` | 8086 | Stores sustained priorities and review history. |
| `discovery-server` | 8761 | Registers Spring service instances with Eureka. |
| `config-server` | 8888 | Supplies Spring configuration for each environment. |

The [sequence diagram](docs/olivesmart/figures/sequence.png) follows a request from the browser to the alerts page. REST handles queries and batch transfers. The events `analysis.requested.v1` and `analysis.completed.v1` trigger computation and alert creation, respectively.

## Table of contents

- [Overview](#overview)
- [Software architecture](#software-architecture)
- [API documentation](#api-documentation)
- [Preview video](#preview-video)
- [Screenshots](#screenshots)
- [Getting started](#getting-started)
  - [Prerequisites](#prerequisites)
  - [Installation](#installation)
- [Usage](#usage)
- [Deep learning study](#deep-learning-study)
- [Tests and continuous integration](#tests-and-continuous-integration)
- [Documents](#documents)
- [Contributing](#contributing)
- [Contact](#contact)
- [License](#license)

---

## API documentation

Business endpoints are available through `http://localhost:8080/api/v1`. Requests require an OAuth 2.0 access token. The server checks both the role and the study area grant.

| Method and relative path | Result |
| --- | --- |
| `GET /me` | Read the current profile. |
| `GET /areas` | List accessible study areas. |
| `GET /datasets/{id}/stats` | Inspect quality and coverage. |
| `POST /imports` | Import a satellite archive. |
| `POST /datasets/{id}/weather-imports` | Create a weather-enriched version. |
| `GET /observations/map` | Read one weekly observation layer. |
| `GET /pixels/{id}/series` | Retrieve one pixel’s history. |
| `GET /models` | Browse available models. |
| `POST /analyses` | Queue a run with an `Idempotency-Key` header. |
| `GET /analyses/{id}` | Track progress. |
| `GET /analyses/{id}/map` | Read spatial results. |
| `GET /analyses/{id}/metrics` | Compare models by period and spatial split. |
| `GET /alerts` | Filter alerts. |
| `PATCH /alerts/{id}/review` | Review an alert with `expectedRevision`. |
| `GET /alerts/export` | Export filtered alerts as CSV. |

Read the model catalog in PowerShell with a valid access token supplied to the session through `OLIVE_ACCESS_TOKEN`.

```powershell
$headers = @{ Authorization = "Bearer $env:OLIVE_ACCESS_TOKEN" }
Invoke-RestMethod -Method Get -Uri "http://localhost:8080/api/v1/models" -Headers $headers
```

### Preview video

[![OliveSmart preview video — click to open the demo](docs/olivesmart/figures/dashboard-run-stats.jpg)](docs/olivesmart/figures/demo.mp4)

> [Open the preview video (`docs/olivesmart/figures/demo.mp4` · 1 min 18)](docs/olivesmart/figures/demo.mp4)

### Screenshots

#### Dashboard and analysis history

![Dashboard and analysis history](docs/olivesmart/figures/dashboard-run-stats.jpg)

#### Meknès map and detector scores for a selected pixel

![Meknès map and detector scores for a selected pixel](docs/olivesmart/figures/pixel-detection.jpg)

#### NDVI forecast errors and detector alert rates

![NDVI forecast errors and detector alert rates](docs/olivesmart/figures/model-comparison-adjustment.jpg)

#### Alerts for the week of December 23, 2024

![Alerts for the week of December 23, 2024](docs/olivesmart/figures/alerts-date-filter.jpg)

Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright).

---

## Getting started

### Prerequisites

- Windows with PowerShell, Git and Docker Desktop with Compose v2.
- JDK 21, Python with `venv` and Node.js 20 with npm.
- The OliveSmart application repository and local configuration. The documentation package alone cannot start the services.
- To reproduce the Meknès study, obtain `olive_data.zip` and the V5 artifacts matching the ML service version.

### Installation

Open PowerShell at the repository root containing `compose.yaml`. For an existing installation, skip to [Usage](#usage).

**1. Prepare both configuration files**

```powershell
if (-not (Test-Path .\.env)) { Copy-Item .\.env.example .\.env }
if (-not (Test-Path .\frontend\.env)) { Copy-Item .\frontend\.env.example .\frontend\.env }
```

Set local secrets in the root `.env` before starting PostgreSQL. The frontend uses `http://localhost:8080` as its gateway and `http://localhost:5173/auth/callback` for the OAuth redirect. Keep passwords and `secrets/auth-jwt.p12` out of Git.

**2. Start dependencies and initialize services**

```powershell
docker compose up -d postgres rabbitmq
docker compose ps
```

Wait for PostgreSQL and RabbitMQ to be ready before running the repository scripts.

```powershell
.\infrastructure\scripts\provision-auth-db.ps1
.\infrastructure\scripts\provision-analysis-db.ps1
.\infrastructure\scripts\provision-alert-db.ps1
.\infrastructure\scripts\generate-auth-keystore.ps1
.\infrastructure\scripts\init-config-repo.ps1
```

**3. Install Python and React dependencies**

```powershell
python -m venv .\backend\ml-service\.venv
.\backend\ml-service\.venv\Scripts\python.exe -m pip install -r .\backend\ml-service\requirements.txt
npm --prefix .\frontend install
```

Prepare weights and parameters in `backend/ml-service/artifacts/v5/`. Follow `backend/ml-service/README.md` to supply a trusted `olive_results_v5.zip` to `infrastructure/scripts/extract-v5-artifacts.ps1` and verify its checksums.

## Usage

**Terminal 1 · Backend**

```powershell
docker compose up -d postgres rabbitmq
.\infrastructure\scripts\start-backend.ps1 -Rebuild
```

**Terminal 2 · React frontend**, from the repository root

```powershell
Set-Location .\frontend
npm run dev
```

Open [OliveSmart](http://localhost:5173) using an `AGRONOME` account with access to Meknès. The interface is in French.

1. In **Jeux de données**, select the weather-enriched dataset. For an empty database, import the satellite archive first, then the [weather CSV](docs/olivesmart/resultats/weather_daily.csv).
2. In **Analyses**, open a completed V5 run or start one for weeks 6–52 of 2024.
3. In **Cartographie**, select **Analyse V5 → S16 · 15/04/2024**. Select a red pixel to inspect detector votes.
4. In **Alertes**, select the same run and filter by week. Confirm findings only after a documented inspection.

**Stop and preserve data**

Press `Ctrl+C` in the frontend terminal, then run these commands from the repository root.

```powershell
.\infrastructure\scripts\stop-backend.ps1
docker compose stop postgres rabbitmq
```

> **Warning** — `docker compose down -v` removes project volumes and can erase observations, accounts and analyses.

---

## Deep learning study

### Forecasting NDVI

V5 uses 2020–2021 for the seasonal baseline, 2022 for tuning, 2023 for threshold calibration and 2024 for retrospective evaluation. The results below cover **53,954 windows in the 2024 spatial holdout**. Lower errors indicate more accurate forecasts.

| Predictor | MAE | RMSE |
| --- | --- | --- |
| **Persistence** | **0.04316** | **0.06489** |
| XGBoost with weather | 0.06309 | 0.08467 |
| XGBoost without weather | 0.06333 | 0.08667 |
| Seasonal median | 0.07271 | 0.09830 |

Persistence reuses the last valid observation from the previous five weeks. It has the lowest forecast error here. It does not participate in detector voting.

### Detecting changes

V5 compares seasonal z-score, Isolation Forest, One-Class SVM, dense and LSTM autoencoders, and two XGBoost regressors with and without weather. Each threshold is the 95th percentile of 2023 scores in the fitting region.

- **420,475** evaluable windows out of 525,131 targets in weeks 6–52 of 2024.
- **17,820** sustained priorities over the period. The same pixel can appear in multiple weeks.
- **2,926** priority pixels in the week of April 15, covering **117.04 ha** on the nominal grid.

Alerts identify locations for inspection. Without independent field observations, their frequency cannot establish diagnostic accuracy.

### Reproducing the study in Google Colab

1. Download the [V5 notebook](docs/olivesmart/documents/OliveSmart_V5.ipynb) and import it into [Google Colab](https://colab.research.google.com/).
2. Use the **Files** pane to upload the source archive to `/content/olive_data.zip`. The notebook reads `olive_pixels_*.csv` and skips `olive_weeks_log.csv`.
3. To reuse the reference weather data, upload [weather_daily.csv](docs/olivesmart/resultats/weather_daily.csv) and set `WEATHER_CSV` to `'/content/weather_daily.csv'`.
4. Run the cells in order and download `olive_results_v5.zip`. Compare the outputs with the [reference results](docs/olivesmart/resultats/).

## Tests and continuous integration

[Jenkins](http://localhost:8090) runs on the Windows host and [SonarQube](http://localhost:9000) runs in Docker. The `OliveSmart-CI` pipeline checks out the Git revision, validates the environment, runs Maven tests, collects JaCoCo reports, submits the SonarQube analysis and checks the Quality Gate.

The [December 23, 2026 Java run](docs/olivesmart/resultats/resultats_tests_jacoco.csv) recorded **96 passing tests** across seven services and **77.8%** line coverage (3,940 of 5,063 lines). Python and React are outside that total.

Sample local checks from the repository root with test databases and environment variables configured.

```powershell
Push-Location .\backend\observation-service
.\mvnw.cmd clean verify
Pop-Location

Push-Location .\backend\ml-service
.\.venv\Scripts\python.exe -m pytest -q
Pop-Location

Push-Location .\frontend
npm run typecheck
npm test
npm run build
Pop-Location
```

## Documents

| Document | Links |
| --- | --- |
| Final report | [Eight-page paper in French](docs/olivesmart/documents/rapport.pdf) |
| AI study | [PDF](docs/olivesmart/documents/etude-ia.pdf) · [Notebook V5](docs/olivesmart/documents/OliveSmart_V5.ipynb) |
| Architecture | [Microservices](docs/olivesmart/figures/architecture.png) · [Sequence](docs/olivesmart/figures/sequence.png) |
| V5 results | [Forecasts](docs/olivesmart/resultats/xgb_regression_metrics.csv) · [Detectors](docs/olivesmart/resultats/comparison.csv) · [Thresholds](docs/olivesmart/resultats/thresholds.csv) |
| Evaluation | [Synthetic injections](docs/olivesmart/resultats/synthetic.csv) · [Weekly totals](docs/olivesmart/resultats/spatial_weekly_summary.csv) |

## Contributing

Create a branch on your fork, add tests and open a pull request. For V5 changes, specify the dataset, weeks and spatial split used for comparison.

## Contact

**Youssef Ghafir** · **Zaid Missa**  
École Marocaine des Sciences de l’Ingénieur (EMSI), Morocco

Open an issue in this repository with steps to reproduce the problem. Remove tokens and credentials from logs before sharing them.

## License

The code license has yet to be specified. Copernicus Sentinel-2 imagery, ERA5 weather data accessed through Open-Meteo and OpenStreetMap basemaps retain their respective terms of use.

---

*OliveSmart · Satellite monitoring of olive orchards in Meknès*
