# OliveSmart — Architecture Frontend & Guide de Recette (Phase 9)

## 1. Flux d’authentification OAuth2 / OIDC (PKCE S256)

1. L’utilisateur non authentifié accède à `/login` et clique sur **« Se connecter avec OliveSmart »**.
2. `oidc-client-ts` découvre `http://localhost:8080/.well-known/openid-configuration`, génère un `code_verifier` / `code_challenge` (`S256`), `state` et `nonce` (stockés temporairement dans `sessionStorage`), puis redirige vers `http://localhost:8080/oauth2/authorize`.
3. `auth-service` (derrière l’API Gateway) authentifie l’utilisateur et redirige vers `http://localhost:5173/auth/callback?code=...&state=...`.
4. `CallbackPage` échange le code sur `POST http://localhost:8080/oauth2/token` (sans aucun secret client).
5. Le jeton d’accès (`access_token`, jamais `id_token`) est conservé **exclusivement en mémoire** (`InMemoryWebStorage`).
6. `GET http://localhost:8080/api/v1/me` charge le profil (`roles`, `areaIds`) avant d’ouvrir l’interface authentifiée.
7. À l’expiration du jeton (15 min, aucun refresh token sur le client public) ou sur `401`, le cache TanStack Query est vidé et l’utilisateur est invité à se réauthentifier proprement.

---

## 2. Correspondance complète Frontend → API Gateway (`http://localhost:8080`)

| Page | Endpoints consommés | Rôles autorisés |
|---|---|---|
| Authentification | `GET /.well-known/openid-configuration`, `GET /oauth2/authorize`, `POST /oauth2/token`, `GET /api/v1/me`, `GET /connect/logout` | Public -> Authentifié |
| Contexte global | `GET /api/v1/areas` | Tous rôles authentifiés |
| Tableau de bord (`/`) | `GET /api/v1/datasets`, `GET /api/v1/datasets/{id}/stats`, `GET /api/v1/analyses`, `GET /api/v1/alerts` | Tous rôles (zone autorisée) |
| Cartographie (`/map`) | `GET /api/v1/observations/map`, `GET /api/v1/analyses/{id}/map`, `GET /api/v1/pixels/{id}/series`, `GET /api/v1/analyses/{id}/pixels/{pixelId}` | Tous rôles (zone autorisée) |
| Jeux de données (`/datasets`) | `GET /api/v1/datasets`, `GET /api/v1/datasets/{id}/stats`, `POST /api/v1/imports`, `GET /api/v1/imports/{id}`, `POST /api/v1/datasets/{id}/weather-imports` | Lecture : tous · Imports : `AGRONOME` |
| Analyses (`/analyses`) | `GET /api/v1/models`, `GET /api/v1/analyses`, `GET /api/v1/analyses/{id}`, `POST /api/v1/analyses` (`Idempotency-Key`), `GET /api/v1/analyses/{id}/export` | Lecture : tous · Création : `AGRONOME` |
| Comparaison modèles (`/models`) | `GET /api/v1/models`, `GET /api/v1/analyses`, `GET /api/v1/analyses/{id}/metrics` | Tous rôles (zone autorisée) |
| Alertes (`/alerts`) | `GET /api/v1/alerts`, `GET /api/v1/alerts/{id}`, `PATCH /api/v1/alerts/{id}/review`, `GET /api/v1/alerts/export` | Lecture/Export : tous · Qualification : `AGRONOME` |
| Utilisateurs (`/users`) | `GET /api/v1/users`, `POST /api/v1/users`, `PUT /api/v1/users/{id}/roles`, `PATCH /api/v1/users/{id}/status`, `PUT /api/v1/users/{id}/areas/{areaId}`, `DELETE /api/v1/users/{id}/areas/{areaId}` | `ADMIN` uniquement |

---

## 3. Points d’attention scientifiques & limitations connues

- **Absence d’API de création de zones d’étude :** le backend n’expose actuellement aucun `POST /api/v1/areas`. L’administration gère les utilisateurs, rôles et attributions de zones existantes (validées côté serveur par Observation Service).
- **Absence d’API d’upload de pièces jointes pour les alertes :** le champ `evidenceRef` est une référence textuelle d’inspection terrain (ex. identifiant de rapport).
- **Pagination curseur des alertes :** `GET /api/v1/alerts` retourne `items`, `count` et `nextCursor` sans compteur total global ; le tableau de bord n’invente donc jamais un total agrégé non exposé par l’API.
- **Représentation cartographique :** les marqueurs Canvas représentent les centroïdes des pixels Sentinel-2 (résolution nominale `20 m × 20 m = 0,04 ha`) et non des polygones cadastraux.
- **Persistance ≠ détecteur d’anomalies :** la persistance est présentée uniquement dans la table et le graphique de prédiction NDVI (MAE/RMSE) et jamais parmi les 7 détecteurs d’anomalies.
- **Aucun score supervisé inventé :** en l’absence de vérité terrain labellisée, précision, rappel et F1 ne sont pas calculés.
