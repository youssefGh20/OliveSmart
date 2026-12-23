# OliveSmart API Gateway

Stateless reactive Spring Cloud Gateway (`port 8080`) serving as the single public entry point for OliveSmart's frontend and external API clients.

- **Spring Boot:** `4.2.1` | **Spring Cloud:** `2026.0.1` (*Paddington SR1*, WebFlux / Netty) | **Java:** `21`
- **Port:** `8080`
- **Database:** None (stateless)
- **Discovery Routing:** Explicit allowlisted routes to `lb://auth-service`, `lb://observation-service`, `lb://analysis-service`, and `lb://alert-service` (`discovery.locator.enabled=false`)

---

## 1. Complete Route Table

| Route ID | Paths | Target | Auth / Special Handling |
|---|---|---|---|
| `auth-oauth2-protocol` | `/.well-known/openid-configuration`, `/.well-known/oauth-authorization-server`, `/oauth2/authorize`, `/oauth2/token`, `/oauth2/jwks`, `/oauth2/revoke`, `/oauth2/introspect`, `/userinfo`, `/connect/logout`, `/login`, `/logout`, `/error`, `/default-ui.css`, `/dev/callback` | `lb://auth-service` | Protocol-specific auth enforced by Auth Service (PKCE, form login + CSRF, client Basic auth) |
| `auth-user-api` | `/api/v1/me`, `/api/v1/users`, `/api/v1/users/**` | `lb://auth-service` | RS256 human JWT (`aud=olivesmart-api`, `token_kind=user`) |
| `observation-imports` | `/api/v1/imports`, `/api/v1/imports/**`, `/api/v1/datasets/*/weather-imports` | `lb://observation-service` | RS256 human JWT; streamed multipart upload (`response-timeout=300s`, no auto-retry) |
| `observation-api` | `/api/v1/areas`, `/api/v1/areas/**`, `/api/v1/datasets`, `/api/v1/datasets/**`, `/api/v1/pixels/**`, `/api/v1/observations/**`, `/api/v1/weather` | `lb://observation-service` | RS256 human JWT |
| `analysis-export` | `/api/v1/analyses/*/export` | `lb://analysis-service` | RS256 human JWT; streaming CSV (`response-timeout=180s`) |
| `analysis-api` | `/api/v1/analyses`, `/api/v1/analyses/**`, `/api/v1/models` | `lb://analysis-service` | RS256 human JWT |
| `alert-export` | `/api/v1/alerts/export` | `lb://alert-service` | RS256 human JWT; streaming CSV (`response-timeout=180s`) |
| `alert-api` | `/api/v1/alerts`, `/api/v1/alerts/**` | `lb://alert-service` | RS256 human JWT |

**Explicitly blocked (`403 Forbidden`, even with a valid user JWT):**
- `/internal/**`, `/eureka/**`, `/config/**`, sensitive Actuator routes, and path-traversal/encoding bypasses (`..`, `%2e`, `%2f`, `%5c`, `;`, `//`).

---

## 2. Security, CORS & Reliability

- **JWT validation (`GatewayJwtValidators`):** Verifies RS256 signature via private Auth Service JWKS (`OLIVE_AUTH_JWKS_URI`), canonical issuer (`OLIVE_AUTH_ISSUER=http://localhost:8080`), `aud=olivesmart-api`, `token_kind=user`, and timestamps. OIDC ID tokens and technical service tokens are rejected with `401`.
- **Service-level authorization preserved:** Role checks (`ADMIN`/`AGRONOME`/`LECTEUR`) and live study-area grant checks remain enforced inside each business microservice. Untrusted inbound identity headers (`X-User-Id`, `X-User-Roles`, `X-User-Areas`, etc.) are stripped before forwarding.
- **Centralized CORS:** Explicit origins from `OLIVE_AUTH_CORS_ALLOWED_ORIGINS` (default `http://localhost:5173,http://127.0.0.1:5173`), allowing `Authorization`, `Content-Type`, `Idempotency-Key`, `X-Correlation-Id`, `X-Requested-With` with credentials enabled (never `*`). `DedupeResponseHeader` prevents duplicate CORS headers.
- **Rate limiting (`RateLimitWebFilter`):** Single-instance in-memory token bucket (`OLIVE_GATEWAY_RATE_LIMIT_RPS=40`, `OLIVE_GATEWAY_RATE_LIMIT_BURST=80`) requiring zero mandatory Redis dependency; returns `429 Too Many Requests` with `Retry-After: 1`. (For multi-instance production scaling, swap in Redis-backed rate limiting.)
- **Observability:** Propagates `X-Correlation-Id`, logs secret-free structured summaries (`method`, `path`, `status`, `durationMs`), exposes minimal public `/actuator/health`, and protects `/actuator/prometheus` & `/actuator/metrics` via HTTP Basic (`OLIVE_METRICS_USER` / `OLIVE_METRICS_PASSWORD`).
- **No automatic retries** on `POST`, `PATCH`, `PUT`, `DELETE`, or multipart uploads; unavailable upstreams return sanitized `503 Service Unavailable`.

---

## 3. OAuth2 / OIDC Authentication Through the Gateway (`http://localhost:8080`)

When running behind API Gateway:
- **Canonical Issuer (`OLIVE_AUTH_ISSUER`):** `http://localhost:8080`
- **Private Auth Base URL (`OLIVE_AUTH_BASE_URL`):** `http://127.0.0.1:8083` (local) or `http://auth-service:8083` (Docker)
- **Private JWKS URI (`OLIVE_AUTH_JWKS_URI`):** `http://127.0.0.1:8083/oauth2/jwks` (local) or `http://auth-service:8083/oauth2/jwks` (Docker)

Discovery (`GET http://localhost:8080/.well-known/openid-configuration`) advertises `http://localhost:8080/oauth2/authorize`, `http://localhost:8080/oauth2/token`, `http://localhost:8080/oauth2/jwks`, and `http://localhost:8080/userinfo`.

### Postman PKCE S256 Setup
- **Auth URL:** `http://localhost:8080/oauth2/authorize`
- **Access Token URL:** `http://localhost:8080/oauth2/token`
- **Callback URL:** `https://oauth.pstmn.io/v1/callback`
- **Client ID:** `olivesmart-dev-public` (no client secret, PKCE S256)
- **Scope:** `openid profile email olivesmart.read olivesmart.write`

---

## 4. Troubleshooting

- **`401 Unauthorized` on `/api/v1/**`:** Confirm you sent the `access_token` (not `id_token`) and that `OLIVE_AUTH_ISSUER` matches across Auth Service, Gateway, and all resource servers (`http://localhost:8080` in Spring Cloud mode).
- **`503 Service Unavailable`:** Check Eureka (`http://127.0.0.1:8761`) to confirm the target service is `UP` and wait up to `5–10s` for Gateway's Eureka client cache refresh.
- **`429 Too Many Requests`:** Raise `OLIVE_GATEWAY_RATE_LIMIT_RPS` / `OLIVE_GATEWAY_RATE_LIMIT_BURST` for local load testing.
