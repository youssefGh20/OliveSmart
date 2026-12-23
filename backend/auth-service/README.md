# OliveSmart Auth Service

Authentication, authorization, and identity management microservice for **OliveSmart**, built with **Java 21**, **Spring Boot 4.2.1**, **Spring Security 7.2.1 OAuth2 Authorization Server**, **PostgreSQL**, and **Flyway**.

Runs locally on `http://127.0.0.1:8083`.

---

## 1. Architecture Overview

Auth Service is an independent microservice with its own PostgreSQL database (`auth_db`), schema (`olivesmart_auth`), and dedicated login role (`olivesmart_auth`). It never shares tables with `observation_db`.

### Responsibilities
- **User management** (`users`, `roles`, `user_roles`) with normalized unique emails and BCrypt (cost 12) password hashing.
- **Role-Based Access Control (RBAC)** with three fixed business roles mapped explicitly to Spring Security authorities:
  - `ADMIN` -> `ROLE_ADMIN`: manages users, roles, account status, and study-area grants.
  - `AGRONOME` -> `ROLE_AGRONOME`: imports datasets, runs analyses, and reviews alerts within authorized study areas.
  - `LECTEUR` -> `ROLE_LECTEUR`: read-only access to maps, statistics, and analysis results within authorized study areas.
- **Study-Area Access Grants** (`study_area_grants`): associates users with study-area UUIDs owned by Observation Service (no cross-database foreign key). Before creating a grant, Auth Service verifies area existence via Observation Service (`GET /internal/areas/{areaId}`) using a least-privilege OAuth2 `client_credentials` token (`scope=area:read`).
- **OAuth2 / OpenID Connect Authorization Server** backed by PostgreSQL JDBC repositories (`oauth2_registered_client`, `oauth2_authorization`, `oauth2_authorization_consent`) so clients, authorizations, and refresh tokens persist across restarts.
- **Asymmetric JWT Signing (RS256)** loaded from a persistent local PKCS12 keystore (`secrets/auth-jwt.p12`) with a deterministic SHA-256 thumbprint `kid`, published via `GET /oauth2/jwks`.
- **Internal Authorization Endpoint** (`GET /internal/access?userId=...&areaId=...`) allowing downstream services to check live user status, study-area grants, and current DB roles.
- **Audit Logging** (`audit_events`) capturing user creation, role updates, status changes, study-area grants/revocations, and authentication successes/failures without recording credentials, tokens, or secrets.

### Ordered Security Filter Chains (`SecurityConfig`)
1. **Order 1 — Authorization Server (`/oauth2/**`, `/.well-known/**`, `/userinfo`, `/connect/logout`)**: Standard OAuth2/OIDC protocol endpoints. Browser requests redirect to `/login`; API calls receive standard RFC 6749 error JSON.
2. **Order 2 — Internal Service API (`/internal/**`)**: Stateless bearer-token chain requiring RS256 signature, configured issuer, `aud=olivesmart-internal`, `token_kind=service`, and `SCOPE_access:read`.
3. **Order 3 — Human REST API (`/api/v1/**`)**: Stateless bearer-token chain requiring RS256 signature, configured issuer, `aud=olivesmart-api`, and `token_kind=user` (machine tokens are rejected). `/api/v1/users/**` requires `ROLE_ADMIN` plus `@PreAuthorize` defense-in-depth.
4. **Order 4 — Browser Login, Logout & Health (`/**`)**: Keeps CSRF protection enabled for `/login`, `/logout`, and consent; exposes `GET /actuator/health` with `show-details=never`; revokes persisted OAuth2 authorizations on browser logout.

### Stateless Access Token Trade-off
When an administrator disables an account, changes roles, or revokes a session, Auth Service immediately deletes the user's persisted rows from `oauth2_authorization` (blocking any further refresh token use) and denies new token issuance. Because JWT access tokens are stateless, already-issued access tokens remain cryptographically valid until their short expiration (`PT15M` by default) unless downstream services perform a live check against `GET /internal/access` (which always enforces current DB `enabled` status, roles, and area grants).

---

## 2. OAuth2 / OIDC Protocol Endpoints

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/.well-known/openid-configuration` | OpenID Connect discovery metadata |
| GET | `/oauth2/jwks` | Public RS256 JWK Set |
| GET | `/oauth2/authorize` | Authorization Code (+ PKCE) authorization endpoint |
| POST | `/oauth2/token` | Token endpoint (`authorization_code`, `refresh_token`, `client_credentials`) |
| POST | `/oauth2/revoke` | Token revocation endpoint |
| GET | `/userinfo` | OpenID Connect UserInfo endpoint (returns stable user UUID `sub`) |
| POST | `/connect/logout` | OIDC RP-initiated logout |

### Registered Clients

| Client ID | Category | Auth Method | Grant Types | PKCE | Refresh Rotation | Scopes |
|---|---|---|---|---|---|---|
| `olivesmart-dev-public` | Development public client | `none` (no secret) | `authorization_code` | Required (`S256`) | No refresh tokens | `openid`, `profile`, `email`, `olivesmart.read`, `olivesmart.write` |
| `olivesmart-bff` | Future confidential BFF / Gateway | `client_secret_basic` / `client_secret_post` | `authorization_code`, `refresh_token` | Required (`S256`) | Enabled (`reuseRefreshTokens=false`) | `openid`, `profile`, `email`, `olivesmart.read`, `olivesmart.write` |
| `observation-service-client` | Internal microservice | `client_secret_basic` / `client_secret_post` | `client_credentials` | N/A | N/A | `access:read` |
| `auth-service-internal-client` | Internal microservice | `client_secret_basic` / `client_secret_post` | `client_credentials` | N/A | N/A | `area:read` |
| `analysis-service-client` | Analysis Service | `client_secret_basic` / `client_secret_post` | `client_credentials` | N/A | N/A | `access:read`, `dataset:read`, `model:read` |
| `ml-service-client` | Future ML Service | `client_secret_basic` / `client_secret_post` | `client_credentials` | N/A | N/A | `dataset:read`, `run:execute` |
| `alert-service-client` | Alert Service | `client_secret_basic` / `client_secret_post` | `client_credentials` | N/A | N/A | `result:read`, `access:read` |

> **Security note on refresh tokens:** Never store refresh tokens in browser `localStorage` or `sessionStorage`. Only confidential server-side BFF/gateway clients receive refresh tokens, with rotation enabled so reused old refresh tokens are rejected (`invalid_grant`).

---

## 3. REST & Internal APIs

| Method | Endpoint | Required Access | Status Codes |
|---|---|---|---|
| `GET` | `/api/v1/me` | Authenticated human user (`token_kind=user`) | `200`, `401`, `403` |
| `POST` | `/api/v1/users` | Human `ADMIN` | `201`, `400`, `401`, `403`, `409` |
| `GET` | `/api/v1/users?page=0&size=20` | Human `ADMIN` | `200`, `400`, `401`, `403` |
| `GET` | `/api/v1/users/{id}` | Human `ADMIN` | `200`, `400`, `401`, `403`, `404` |
| `PUT` | `/api/v1/users/{id}/roles` | Human `ADMIN` | `200`, `400`, `401`, `403`, `404`, `409` |
| `PATCH` | `/api/v1/users/{id}/status` | Human `ADMIN` | `200`, `400`, `401`, `403`, `404`, `409` |
| `PUT` | `/api/v1/users/{id}/areas/{areaId}` | Human `ADMIN` | `200`, `400`, `401`, `403`, `404`, `503` |
| `DELETE` | `/api/v1/users/{id}/areas/{areaId}` | Human `ADMIN` | `204`, `400`, `401`, `403`, `404` |
| `GET` | `/internal/access?userId=UUID&areaId=UUID` | Service token (`token_kind=service`, `SCOPE_access:read`) | `200`, `400`, `401`, `403` |

---

## 4. Local Setup & Startup (Windows PowerShell)

### Prerequisites
- Docker Desktop running the existing OliveSmart PostgreSQL container (`docker compose up -d postgres`).
- Java 21+ configured in `JAVA_HOME` (Maven wrapper uses `JAVA_HOME`).

### Step 1: Configure `.env`
Copy any missing variables from `.env.example` into your local `.env` (never commit `.env` or `secrets/`):
- `OLIVE_AUTH_DB_PASSWORD`
- `OLIVE_AUTH_ISSUER=http://127.0.0.1:8083`
- `OLIVE_AUTH_KEYSTORE_PATH=../../secrets/auth-jwt.p12`
- `OLIVE_AUTH_KEYSTORE_PASSWORD`
- `OLIVE_AUTH_KEY_ALIAS=olivesmart-auth-jwt`
- `OLIVE_AUTH_BOOTSTRAP_ENABLED=true` (only for initial local bootstrap; set to `false` afterward)
- `OLIVE_AUTH_BOOTSTRAP_ADMIN_EMAIL`
- `OLIVE_AUTH_BOOTSTRAP_ADMIN_PASSWORD` (min 12 chars, max 72 UTF-8 bytes)
- `OLIVE_AUTH_BFF_CLIENT_SECRET`
- `OLIVE_AUTH_OBSERVATION_CLIENT_SECRET`
- `OLIVE_AUTH_SERVICE_CLIENT_SECRET`
- `OLIVE_AUTH_ANALYSIS_CLIENT_SECRET`
- `OLIVE_AUTH_ML_CLIENT_SECRET`
- `OLIVE_AUTH_ALERT_CLIENT_SECRET`

### Step 2: Provision `auth_db` and `auth_test_db` (Idempotent)
```powershell
.\infrastructure\scripts\provision-auth-db.ps1
```
Creates the dedicated `olivesmart_auth` login role, `auth_db`, `auth_test_db`, and `olivesmart_auth` schema without modifying `observation_db` or Docker volumes.

### Step 3: Generate Persistent RSA Keystore (Idempotent)
```powershell
.\infrastructure\scripts\generate-auth-keystore.ps1
```
Creates a 2048-bit RSA PKCS12 keystore at `secrets/auth-jwt.p12` (ignored by Git). Re-running preserves the existing signing key so JWT verification keys stay stable across restarts.

### Step 4: Load `.env` and Start Auth Service
```powershell
Get-Content .env | ForEach-Object {
    if ($_ -match '^([^#=]+)=(.*)$') {
        [Environment]::SetEnvironmentVariable($matches[1].Trim(), $matches[2].Trim(), 'Process')
    }
}
cd backend\auth-service
.\mvnw.cmd spring-boot:run
```

### Step 5: Run Automated Tests
Tests run against the isolated `auth_test_db` database (`application-test.properties`) and never touch `observation_db` or `auth_db`:
```powershell
cd backend\auth-service
.\mvnw.cmd test
```

---

## 5. Authenticating with Postman (Authorization Code + PKCE)

### Public Development Client (`olivesmart-dev-public`)
1. Open a Postman request (e.g., `GET http://127.0.0.1:8083/api/v1/me`) -> **Authorization** tab -> **Type: OAuth 2.0**.
2. Configure **New Token**:
   - **Grant Type:** `Authorization Code (With PKCE)`
   - **Callback URL:** `https://oauth.pstmn.io/v1/callback` (uncheck *Authorize using browser* or keep Postman's callback)
   - **Auth URL:** `http://127.0.0.1:8083/oauth2/authorize`
   - **Access Token URL:** `http://127.0.0.1:8083/oauth2/token`
   - **Client ID:** `olivesmart-dev-public`
   - **Client Secret:** *(leave empty)*
   - **Code Challenge Method:** `SHA-256`
   - **Scope:** `openid profile email olivesmart.read olivesmart.write`
   - **Client Authentication:** `Send client credentials in body`
3. Click **Get New Access Token**, sign in with your bootstrap administrator email/password, and click **Use Token**.

### Confidential BFF Client (`olivesmart-bff`) — Testing Refresh Token Rotation
1. Same setup as above, except:
   - **Client ID:** `olivesmart-bff`
   - **Client Secret:** value of `OLIVE_AUTH_BFF_CLIENT_SECRET`
   - **Client Authentication:** `Send as Basic Auth header`
2. Exchange the returned `refresh_token` via `POST http://127.0.0.1:8083/oauth2/token` (`x-www-form-urlencoded`: `grant_type=refresh_token`, `refresh_token=<token>`).
3. Observe a new rotated `refresh_token`; re-submitting the previous `refresh_token` returns `400 invalid_grant`.
4. Revoke an active refresh token via `POST http://127.0.0.1:8083/oauth2/revoke` (`token=<refresh_token>`, `token_type_hint=refresh_token`).

### Internal Service Client Credentials (`observation-service-client`)
```http
POST http://127.0.0.1:8083/oauth2/token
Authorization: Basic <base64(observation-service-client:OLIVE_AUTH_OBSERVATION_CLIENT_SECRET)>
Content-Type: application/x-www-form-urlencoded

grant_type=client_credentials&scope=access:read
```

---

## 6. Production Hardening Roadmap (Pre-Deployment)
- Add **login rate limiting / brute-force throttling** (e.g., Bucket4j or reverse-proxy / API Gateway rate limits on `/login` and `/oauth2/token`) before any non-localhost deployment.
- Terminate **HTTPS/TLS** in front of the authorization server and update `OLIVE_AUTH_ISSUER` to `https://...`.
- Move keystore/client secrets into a dedicated secrets manager (Vault / cloud KMS) with planned key rotation (dual-key JWKS window).
- Integrate the API Gateway / BFF and protect Observation Service public `/api/v1/**` endpoints as an OAuth2 Resource Server calling `GET /internal/access`.
