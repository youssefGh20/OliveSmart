# OliveSmart Frontend (React + TypeScript + Leaflet)

Interface web de recherche agronomique pour la plateforme **OliveSmart** (surveillance satellitaire Sentinel-2 des oliveraies de Meknès, Maroc).

> **Important :** Toutes les requêtes métier et d’authentification passent exclusivement par la **Spring Cloud API Gateway (`http://localhost:8080`)**. Le navigateur ne contacte jamais directement les ports privés des microservices (`8082–8086`, `8761`, `8888`).

---

## 1. Stack technique

- **React 19** + **Vite 8** + **TypeScript (mode `strict`)**
- **Tailwind CSS v4** + composants accessibles inspirés **shadcn/ui** (`@radix-ui/react-dialog`, `@radix-ui/react-slot`, `class-variance-authority`, `clsx`, `tailwind-merge`)
- **React Router v7** (routes protégées + garde par rôle)
- **oidc-client-ts** (OAuth2 / OIDC **Authorization Code + PKCE S256**, jeton d’accès conservé strictement en mémoire, état PKCE transitoire en `sessionStorage`, jamais en `localStorage`)
- **Axios** (instance unique partagée avec corrélation `X-Correlation-Id` et normalisation des erreurs HTTP)
- **TanStack Query v5** (cache indexé par zone/jeu/analyse, invalidation automatique, vidage à la déconnexion)
- **Leaflet** + **React Leaflet v5** (rendu **Canvas** haute performance pour 11 173+ centroïdes de pixels, pagination curseur progressive + annulation `AbortController`)
- **Recharts** (courbes temporelles NDVI avec lacunes explicites `connectNulls={false}` et graphiques séparés prédiction vs détection)
- **React Hook Form** + **Zod** (validation métier côté client alignée sur le backend)
- **Vitest** + **Testing Library** (tests unitaires et d’intégration isolés)

---

## 2. Structure feature-first

```text
frontend/
  src/
    app/
      layouts/       # AppLayout, AppSidebar (filtrée par rôle), AppHeader
      providers/     # AppProviders (QueryClient + Auth + Workspace), WorkspaceContext
      router/        # AppRouter (routes publiques OIDC + protégées + ADMIN)
    features/
      auth/          # oidcClient, AuthProvider, RouteGuards, LoginPage, CallbackPage, UnauthorizedPage
      dashboard/     # DashboardPage (métriques agrégées réelles)
      datasets/      # datasetsApi, useDatasets, DatasetsPage (stats + imports ZIP/CSV + météo CSV)
      observations/  # observationsApi (carte GeoJSON + séries temporelles pixel)
      map/           # useProgressiveMapLoader, CanvasPixelLayer, PixelDetailPanel, MapPage
      analyses/      # analysesApi, useAnalyses, createAnalysisSchema, AnalysesPage
      models/        # ModelsComparisonPage (MAE/RMSE séparés des taux d'alerte)
      alerts/        # alertsApi, useAlerts, reviewAlertSchema, AlertsPage (verrou optimiste 409 + CSV)
      users/         # usersApi, UsersPage (administration ADMIN + ConfirmDialog)
    shared/
      api/           # httpClient Axios + normalisation d'erreurs HTTP
      components/    # Button, Card, StatusBadge, FormControls, ConfirmDialog, DataTable, Selectors, TimeSeriesChart, MapLegend
      constants/     # Libellés scientifiques français et palettes de couleurs
      lib/           # env, cn, formatters FR & calendrier non-ISO 52 semaines
      types/         # Interfaces TypeScript alignées 1:1 sur les DTO Java
    styles/
      globals.css    # Design system OliveSmart (#426B45 / #203D2B / #F7F8F5)
    test/            # Suites Vitest isolées
```

---

## 3. Variables d’environnement (`frontend/.env`)

Copier `.env.example` vers `.env` :

| Variable | Valeur par défaut | Rôle |
|---|---|---|
| `VITE_API_BASE_URL` | `http://localhost:8080` | URL de base de l’API Gateway |
| `VITE_OIDC_AUTHORITY` | `http://localhost:8080` | Émetteur OIDC canonique exposé via Gateway |
| `VITE_OIDC_CLIENT_ID` | `olivesmart-dev-public` | Client public PKCE (aucun secret dans le SPA) |
| `VITE_OIDC_REDIRECT_URI` | `http://localhost:5173/auth/callback` | URI de retour exacte enregistrée dans Auth Service |
| `VITE_OIDC_POST_LOGOUT_REDIRECT_URI` | `http://localhost:5173/login` | URI de retour après déconnexion OIDC |
| `VITE_OIDC_SCOPE` | `openid profile email olivesmart.read olivesmart.write` | Scopes OAuth2 demandés |

---

## 4. Commandes (Windows PowerShell)

```powershell
Set-Location .\frontend
Copy-Item .env.example .env

# Installer les dépendances
npm install

# Démarrer le serveur de développement sur http://localhost:5173
npm run dev

# Vérification TypeScript stricte, lint, tests et build production
npm run typecheck
npm run lint
npm test
npm run build
```

Consultez également [docs/frontend-architecture.md](../docs/frontend-architecture.md) pour la correspondance complète des endpoints backend et le guide de recette manuelle.
