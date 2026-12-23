# OliveSmart — Phase 10.5 Jenkins CI Pipeline & SonarQube Integration

This document explains the multi-microservice Jenkins CI pipeline defined in [Jenkinsfile](../Jenkinsfile), its helper scripts under `infrastructure/scripts/ci/`, the required Jenkins credentials, and exact manual setup/testing steps on Windows.

---

## 1. Pipeline Architecture Overview

The pipeline validates, builds, tests, measures JaCoCo coverage, runs per-microservice SonarQube analysis, and enforces SonarQube Quality Gates for all **7 Java microservices** sequentially:

1. `config-server`
2. `discovery-server`
3. `auth-service`
4. `observation-service`
5. `analysis-service`
6. `alert-service`
7. `api-gateway`

### Key Design Properties
- **Zero duplicate checkout & secure local cloning:** `skipDefaultCheckout(true)` ensures only Stage 1 handles checkout. By default (`CHECKOUT_MODE=local`), Stage 1 cleans only the Jenkins workspace (`deleteDir()`) and clones `C:/Users/LENOVO/Desktop/OliveSmart` via Windows `bat` using `git clone --no-local` — without enabling Jenkins's global `ALLOW_LOCAL_CHECKOUT` flag. Switching `CHECKOUT_MODE=scm` uses `checkout scm` for future remote GitHub checkouts.
- **No concurrent runs:** `disableConcurrentBuilds()` protects shared isolated test databases (`*_test_db`) and test RabbitMQ exchanges from concurrent interference.
- **Strict agricultural data isolation:** Tests exclusively target `observation_test_db`, `auth_test_db`, `analysis_test_db`, `alert_test_db`, and isolated `olivesmart.test.events` / `olivesmart.alerttest.events` RabbitMQ exchanges. Production databases (`observation_db`, `auth_db`, `analysis_db`, `alert_db`) are never modified.
- **No rebuilding during SonarQube stage:** Stage 5 invokes `org.sonarsource.scanner.maven:sonar-maven-plugin:sonar` directly so compiled classes, Surefire XML reports, and `target/site/jacoco/jacoco.xml` produced in Stage 3 are preserved verbatim.
- **Local Quality Gate polling (no webhooks/ngrok required):** Every service runs with `-Dsonar.qualitygate.wait=true` (`300s` timeout), and Stage 6 enforces a strict `OK` Quality Gate across all 7 microservices.

---

## 2. Stage-by-Stage Breakdown

| Stage | Purpose | Helper / Command |
|---|---|---|
| **1. Checkout** | In `local` mode (default): safely cleans only the Jenkins workspace (`deleteDir()`), clones `C:/Users/LENOVO/Desktop/OliveSmart` via Windows `bat` (`git clone --no-local`), and logs the checked-out commit. In `scm` mode: runs `checkout scm` for remote GitHub repositories. | `deleteDir()` + `bat` (`git clone --no-local`) or `checkout scm` |
| **2. Environment validation** | Verifies Java 21+, Git, Docker, all 7 `mvnw.cmd`/`pom.xml` files, Jenkins test secret env vars, PostgreSQL container + 4 isolated `*_test_db` databases/schemas (read-only), RabbitMQ container health, workspace-local ephemeral PKCS12 keystore (`secrets/auth-jwt.p12`), and SonarQube `UP` status. | `infrastructure/scripts/ci/validate-env.ps1` |
| **3. Build and tests** | Runs `.\mvnw.cmd -B clean verify` sequentially for all 7 microservices with `MAVEN_OPTS=-Xms128m -Xmx512m`, generating compiled bytecode, JUnit XML reports, `target/jacoco.exec`, `target/site/jacoco/jacoco.xml`, and `target/site/jacoco/index.html`. | `mvnw.cmd -B clean verify` |
| **4. Coverage reports** | Verifies `jacoco.exec`, `jacoco.xml`, and `index.html` exist and are valid for every service, prints a Line & Branch coverage table (`ci-reports/coverage-summary.txt`), fails if any report is missing, and archives reports in Jenkins. | `infrastructure/scripts/ci/verify-coverage.ps1` |
| **5. SonarQube analysis** | Runs `sonar-maven-plugin:sonar` separately per microservice inside `withSonarQubeEnv('SonarQube-OliveSmart')` using each project's dedicated SonarQube token, importing `target/site/jacoco/jacoco.xml` and waiting for each Compute Engine Quality Gate (`sonar.qualitygate.wait=true`). | `infrastructure/scripts/ci/run-sonar-analysis.ps1` |
| **6. Quality Gate** | Aggregates all 7 `ci-reports/sonar-*.json` results, prints `ci-reports/quality-gate-summary.txt`, and **fails the pipeline** if any microservice's Quality Gate is not `OK`. | `infrastructure/scripts/ci/check-quality-gates.ps1` |
| **Post-build actions** | Always publishes Surefire/Failsafe JUnit XML reports (even on failure), archives available JaCoCo reports and CI summaries, and prints final status. | `junit`, `archiveArtifacts` |

---

## 3. Required Jenkins Credentials

Create **13 Secret text credentials** in Jenkins under **Manage Jenkins → Credentials → System → Global credentials (unrestricted) → Add Credentials** (Kind: **Secret text**, Scope: **Global**):

### A. Test Infrastructure Credentials (6 Secret text entries)

Copy each value from your local `.env` file (never commit `.env` or hardcode these values):

| Jenkins Credential ID | Source Variable in `.env` | Purpose |
|---|---|---|
| `olive-db-password` | `OLIVE_DB_PASSWORD` | `observation-service` tests (`observation_test_db`) |
| `olive-auth-db-password` | `OLIVE_AUTH_DB_PASSWORD` | `auth-service` tests (`auth_test_db`) |
| `olive-auth-keystore-password` | `OLIVE_AUTH_KEYSTORE_PASSWORD` | Ephemeral workspace PKCS12 keystore for `auth-service` tests (min. 6 chars) |
| `olive-analysis-db-password` | `OLIVE_ANALYSIS_DB_PASSWORD` | `analysis-service` tests (`analysis_test_db`) |
| `olive-alert-db-password` | `OLIVE_ALERT_DB_PASSWORD` | `alert-service` tests (`alert_test_db`) |
| `olive-rabbit-password` | `OLIVE_RABBIT_PASSWORD` | `analysis-service` & `alert-service` isolated test RabbitMQ exchanges |

### B. Per-Microservice SonarQube Project Tokens (7 Secret text entries)

In SonarQube (`http://localhost:9000`), create the 7 projects below (or use your existing ones) and generate a **Project Analysis Token** for each project (**Project → Project Settings / My Account → Security → Generate Tokens**):

| Microservice | SonarQube Project Key | Jenkins Credential ID |
|---|---|---|
| `config-server` | `olivesmart-config-server` | `sonar-config-token` |
| `discovery-server` | `olivesmart-discovery-server` | `sonar-discovery-token` |
| `auth-service` | `olivesmart-auth-service` | `sonar-auth-token` |
| `observation-service` | `OliveSmart-Observation-Service` | `sonar-observation-token` |
| `analysis-service` | `olivesmart-analysis-service` | `sonar-analysis-token` |
| `alert-service` | `olivesmart-alert-service` | `sonar-alert-token` |
| `api-gateway` | `olivesmart-api-gateway` | `sonar-gateway-token` |

> **Important:** Make sure the **SonarQube Server** configured under **Manage Jenkins → System → SonarQube servers** is named exactly **`SonarQube-OliveSmart`** with Server URL **`http://localhost:9000`**.

---

## 4. Required Jenkins Plugins & Host Prerequisites

1. **Jenkins plugins** (install via **Manage Jenkins → Plugins** if not already installed):
   - `Pipeline` (`workflow-aggregator`)
   - `Git`
   - `Credentials Binding`
   - `JUnit`
   - `SonarQube Scanner for Jenkins`
   - `Timestamper`
2. **Windows Service Account access to Docker & Git:**
   - Ensure the Windows account running the Jenkins service can execute `java`, `git`, `docker`, and `powershell` from `PATH`, and can reach the Docker daemon (`docker ps`).
   - If Jenkins runs under `LocalSystem` and cannot access Docker Desktop named pipes, either configure the Jenkins Windows service to log on as your Windows user account (`services.msc → Jenkins → Properties → Log On`) or add the service account to the `docker-users` group and restart Jenkins.
3. **Pre-running infrastructure containers:**
   - Docker **PostgreSQL** (`127.0.0.1:5434`, with `observation_test_db`, `auth_test_db`, `analysis_test_db`, `alert_test_db` provisioned)
   - Docker **RabbitMQ** (`127.0.0.1:5673`)
   - Docker **SonarQube Community Build** (`http://localhost:9000`)
   - **Important:** Stop any running local Spring Boot backend JARs (`stop-backend.ps1`) only if running inside the same folder — Jenkins uses its own workspace folder, so host JARs do not lock Jenkins workspace files.

---

## 5. Manual Setup & Local Git Testing Instructions (Windows)

### Step 1 — Ensure changes are committed to your local Git repository
Jenkins checks out committed Git history when using **Pipeline script from SCM**. Before triggering the job locally, inspect `git status` and commit your desired files locally (without pushing to GitHub if you want local-only testing first). Make sure `.env`, `secrets/`, `target/`, and `ci-reports/` stay untracked/ignored.

### Step 2 — Verify local infrastructure is up before running the Jenkins job
```powershell
cd C:\Users\LENOVO\Desktop\OliveSmart
docker ps --format "table {{.Names}}\t{{.Status}}\t{{.Ports}}"
Invoke-RestMethod http://localhost:9000/api/system/status
```

### Step 3 — Create the Jenkins Pipeline job (`http://localhost:8090`)
1. Open **`http://localhost:8090`** → click **New Item**.
2. Name: **`OliveSmart-Backend-CI`**, choose **Pipeline**, click **OK**.
3. Scroll to **Pipeline**:
   - **Definition:** `Pipeline script` *(instead of `Pipeline script from SCM` with `file:///`, which Jenkins blocks by default under `SECURITY-2478` without `ALLOW_LOCAL_CHECKOUT`)*
   - Paste the contents of [Jenkinsfile](../Jenkinsfile) into the **Script** box (keep **Use Groovy Sandbox** checked).
4. Click **Save**.

### Step 4 — Run and verify
1. Click **Build Now** on `OliveSmart-Backend-CI`.
2. Open **Stage View** or **Console Output** and verify all 6 stages:
   - **1. Checkout:** displays exact local Git commit SHA and message (only one checkout).
   - **2. Environment validation:** confirms Java, Git, Docker, all 7 `mvnw.cmd`, all 4 isolated `*_test_db` DBs, RabbitMQ, workspace keystore, and SonarQube `UP`.
   - **3. Build and tests:** all 7 services pass `mvnw.cmd -B clean verify` (96 tests total, 0 failures).
   - **4. Coverage reports:** prints the 7-row JaCoCo Line & Branch coverage table and archives `jacoco.xml` + `index.html`.
   - **5. SonarQube analysis:** scans all 7 projects sequentially using each project's dedicated token and `target/site/jacoco/jacoco.xml`.
   - **6. Quality Gate:** prints the 7-row Quality Gate table (`OK` vs `ERROR`) and fails the build if any service fails its Quality Gate.
3. Verify Jenkins **Test Result** link shows all 96 JUnit tests and **Build Artifacts** contains `backend/*/target/site/jacoco/**`, `ci-reports/coverage-summary.txt`, and `ci-reports/quality-gate-summary.txt`.
4. Open **`http://localhost:9000`** and verify all 7 `olivesmart-*` projects display real non-zero coverage, test counts, and Quality Gate status.

### Step 5 — Switching to GitHub SCM later
No edits to [Jenkinsfile](../Jenkinsfile) are required:
1. Change **Pipeline → Definition** from `Pipeline script` to **`Pipeline script from SCM`** (`Git`, your GitHub repository URL + credential, Script Path `Jenkinsfile`).
2. Run with **`CHECKOUT_MODE = scm`** (or make `'scm'` the first choice once migrated to GitHub).
