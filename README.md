# OliveSmart

**Plateforme intelligente de surveillance satellitaire et de détection d'anomalies végétatives des oliveraies (Meknès, Maroc).**

Développé par **Youssef Ghafir** et **Zaid Missa**.

---

## Présentation du projet

**OliveSmart** combine l'imagerie satellitaire multi-temporelle **Sentinel-2** (indices spectraux `NDVI`, `NDRE`, `NDWI`, `SAVI`), les données météorologiques régionales (**Open-Meteo ERA5**) et des modèles de **Machine Learning / Deep Learning (pipeline V5)** afin de repérer les changements inhabituels de végétation dans les oliveraies de la zone de Meknès.

L'application repose sur une **architecture microservices** découplée :
- **Backend Java / Spring Boot & Spring Cloud** pour la passerelle API, la sécurité OAuth2/OIDC, la gestion des observations satellitaires, l'orchestration des analyses et la gestion des alertes.
- **Service IA Python / FastAPI** dédié à l'inférence scientifique des modèles entraînés (détection d'anomalies et prédiction NDVI).
- **Frontend React / TypeScript / Leaflet** offrant un tableau de bord, une carte interactive haute densité, des courbes temporelles par pixel, la comparaison des modèles et un workflow de qualification des alertes.

> **Intégrité scientifique :** les points affichés correspondent à une grille satellitaire Sentinel-2 d'environ **20 × 20 m** (non cadastrale). Une alerte prioritaire soutenue signale une anomalie à vérifier sur le terrain et ne constitue pas un diagnostic agronomique automatique.

### Jeu de données de référence (Meknès, 2020–2024)

| Indicateur | Valeur |
|---|---|
| Pixels suivis (grille 20 × 20 m) | **11 173** |
| Observations satellitaires totales | **2 904 979** |
| Observations valides | **2 128 814** |
| Observations invalides (masquées à `NULL`) | **776 165** |
| Enregistrements météo quotidiens (ERA5, 2019–2024) | **1 949 jours** |
| Calendrier scientifique | **52 semaines/an** (à partir du 1er janvier, non ISO) |

---

## Aperçu de l'application

### Tableau de bord
Synthèse agrégée de la zone *Meknès – oliveraies* : suivi des **11 173 pixels**, des **2 128 814 observations valides**, de la tendance annuelle du NDVI moyen (2020–2024) et des exécutions d'analyses V5.

![Tableau de bord OliveSmart](docs/screenshots/tableau-de-bord.png)

### Cartographie interactive (Analyse V5 — Semaine 16 / 2024)
Affichage haute densité sur Leaflet des 11 173 centroïdes Sentinel-2 avec légende mutuellement exclusive (*Sans consensus d'anomalie*, *Consensus sans priorité soutenue*, *Priorité soutenue*, *Abstention*) et calcul de la surface nominale en priorité soutenue (**117,04 ha**).

![Cartographie interactive Analyse V5](docs/screenshots/cartographie-analyse-v5.png)

### Détail d'un pixel — Détection et prédiction
Fiche latérale organisée en trois onglets (*Indices spectraux*, *Détection et prédiction*, *Historique*) affichant les coordonnées WGS84, le consensus des familles de modèles et les scores, seuils et résultats de chaque détecteur.

![Détail d'un pixel - Détection et prédiction](docs/screenshots/details-pixel-detection.png)

### Comparaison des modèles V5
Séparation rigoureuse entre les erreurs de prédiction NDVI (`MAE` et `RMSE`, comparées à la baseline de persistance) et les taux d'alerte des détecteurs d'anomalies, filtrables par partition spatiale (*Zone d'ajustement*, *Réserve spatiale*, *Ensemble des pixels*).

![Comparaison des modèles V5](docs/screenshots/comparaison-modeles.png)

### Alertes prioritaires
Consultation et filtrage des alertes issues des priorités soutenues par exécution d'analyse, statut et période, avec compteurs agrégés en temps réel et export CSV.

![Alertes prioritaires](docs/screenshots/alertes-prioritaires.png)

### Jeux de données versionnés
Suivi immuable des versions *Sentinel-2 seul* et *Sentinel-2 + Météo*, empreintes `SHA-256` et statistiques annuelles détaillées sur le calendrier à 52 semaines.

![Jeux de données versionnés](docs/screenshots/jeux-de-donnees.png)

### Gestion des utilisateurs et droits d'accès (ADMIN)
Administration sécurisée des comptes utilisateurs (hachage `BCrypt`), attribution des rôles (`Administrateur`, `Agronome`, `Lecteur`) et contrôle des zones d'étude autorisées.

![Gestion des utilisateurs et droits d'accès](docs/screenshots/gestion-utilisateurs.png)

---

## Architecture globale

### Schéma d'architecture des microservices

```mermaid
flowchart TB
    User["Utilisateur (Navigateur)"] --> Frontend["Frontend React + Vite + Leaflet (Port 5173)"]
    Frontend -->|"HTTPS / HTTP + JWT OAuth2"| Gateway["API Gateway - Spring Cloud Gateway (Port 8080)"]

    subgraph InfraCloud["Infrastructure Spring Cloud"]
        Config["Config Server - Depot Git (Port 8888)"]
        Eureka["Discovery Server - Eureka (Port 8761)"]
    end

    Gateway -->|"Routage lb:// via Eureka"| Auth["Auth Service - OAuth2 / OIDC (Port 8083)"]
    Gateway -->|"Routage lb:// via Eureka"| Obs["Observation Service (Port 8082)"]
    Gateway -->|"Routage lb:// via Eureka"| Analysis["Analysis Service (Port 8084)"]
    Gateway -->|"Routage lb:// via Eureka"| Alert["Alert Service (Port 8086)"]

    Obs -.->|"Verification acces zone"| Auth
    Analysis -.->|"Verification acces zone"| Auth
    Alert -.->|"Verification acces zone"| Auth

    Analysis -->|"Evenement analysis.requested.v1"| Rabbit["RabbitMQ (Port 5673 / UI 15673)"]
    Rabbit -->|"Consommation asynchrone"| ML["ML Service - Python FastAPI V5 (Port 8085)"]
    ML -->|"Lecture donnees internes (JWT technique)"| Obs
    ML -->|"Envoi lots de resultats et metriques"| Analysis
    Analysis -->|"Evenement analysis.completed.v1"| Rabbit
    Rabbit -->|"Creation automatique d alertes"| Alert
    Alert -->|"Lecture priorites soutenues"| Analysis

    subgraph Databases["PostgreSQL + PostGIS (Port 5434) - Bases isolees"]
        DBAuth[("auth_db")]
        DBObs[("observation_db")]
        DBAnalysis[("analysis_db")]
        DBAlert[("alert_db")]
    end

    Auth --> DBAuth
    Obs --> DBObs
    Analysis --> DBAnalysis
    Alert --> DBAlert

    Auth -.-> Config
    Obs -.-> Config
    Analysis -.-> Config
    Alert -.-> Config
    Gateway -.-> Config

    Auth -.-> Eureka
    Obs -.-> Eureka
    Analysis -.-> Eureka
    Alert -.-> Eureka
    Gateway -.-> Eureka
```

### Flux asynchrone d'une analyse et génération d'alertes

```mermaid
sequenceDiagram
    actor Agro as Agronome (Frontend)
    participant GW as API Gateway
    participant Auth as Auth Service
    participant Ana as Analysis Service
    participant MQ as RabbitMQ
    participant ML as ML Service (Python V5)
    participant Obs as Observation Service
    participant Alrt as Alert Service

    Agro->>GW: POST /api/v1/analyses (JWT humain)
    GW->>Ana: Transmet la requete
    Ana->>Auth: Verifie role AGRONOME + droit sur la zone
    Ana->>Ana: Cree l execution (analysis_run) + outbox
    Ana-->>Agro: 202 Accepted (identifiant d analyse)
    Ana->>MQ: Publie analysis.requested.v1
    MQ->>ML: Delivre la demande d analyse
    ML->>Obs: Recupere observations + meteo (pagination par curseur)
    ML->>ML: Pretraitement V5 + 4 detecteurs + 2 predicteurs XGBoost
    ML->>Ana: Envoie les resultats par lots + metriques
    Ana->>MQ: Publie analysis.completed.v1
    MQ->>Alrt: Delivre l evenement de fin d analyse
    Alrt->>Ana: Recupere les pixels en priorite soutenue
    Alrt->>Alrt: Cree les alertes (statut OPEN) + journal d audit
```

---

## Rôle de chaque microservice

| Service | Technologie | Port | Base de données | Responsabilité principale |
|---|---|---|---|---|
| **frontend** | React, TypeScript, Vite, Tailwind, Leaflet, Recharts | `5173` | — | Interface utilisateur en français : tableau de bord, carte interactive, séries temporelles, analyses, comparaison de modèles, alertes et gestion des utilisateurs. |
| **api-gateway** | Spring Cloud Gateway, Spring Security | `8080` | — | Point d'entrée unique public : routage dynamique vers les services via Eureka, gestion CORS et proxying OAuth2/OIDC. |
| **config-server** | Spring Cloud Config Server | `8888` | Dépôt Git local | Centralisation versionnée des configurations non sensibles (`config-repo/`) par service et par profil (`local`, `docker`, `prod`). |
| **discovery-server** | Spring Cloud Netflix Eureka | `8761` | — | Annuaire de services : enregistrement, battements de cœur (heartbeats) et découverte dynamique des instances. |
| **auth-service** | Spring Boot, Spring Security OAuth2 Authorization Server | `8083` | `auth_db` | Authentification OAuth2/OIDC (Authorization Code + PKCE S256 et Client Credentials), émission de JWT signés RS256, gestion des utilisateurs, rôles (`ADMIN`, `AGRONOME`, `LECTEUR`), autorisations par zone d'étude et audit. |
| **observation-service** | Spring Boot, Spring JDBC, Flyway, PostGIS | `8082` | `observation_db` | Import asynchrone d'archives ZIP Sentinel-2 et de CSV météo, versionnage immuable des jeux de données, masquage qualité (`observation_ml`), API cartographique GeoJSON paginée, statistiques et séries temporelles par pixel. |
| **analysis-service** | Spring Boot, Spring Data JPA, Spring AMQP, Flyway | `8084` | `analysis_db` | Orchestration des exécutions d'analyses (idempotence, baux d'exécution, lots de résultats dédupliqués, métriques, inbox/outbox fiable) et exposition des résultats géographiques et statistiques. |
| **ml-service** | Python, FastAPI, PyTorch, Scikit-learn, XGBoost, Pika | `8085` | — | Chargement des modèles V5 entraînés (`Isolation Forest`, `One-Class SVM`, `Autoencoder`, `LSTM-AE`, `XGBoost` avec/sans météo), prétraitement saisonnier, calcul du consensus, des priorités soutenues et des métriques. |
| **alert-service** | Spring Boot, Spring Data JPA, Spring AMQP, Flyway | `8086` | `alert_db` | Création automatique et idempotente des alertes à partir des priorités soutenues, filtrage, statistiques agrégées, qualification par les agronomes (`CONFIRMED`, `REJECTED`, `INDETERMINATE`), historique immuable des revues, audit et export CSV. |

---

## Comment fonctionne OliveSmart ?

1. **Authentification et contrôle d'accès strict**
   - Toutes les requêtes du navigateur transitent exclusivement par l'**API Gateway (`http://localhost:8080`)**.
   - Les utilisateurs s'authentifient via le flux **OAuth2 / OIDC Authorization Code + PKCE (S256)** et reçoivent un jeton **JWT RS256** (`olivesmart-api`).
   - Les appels inter-services utilisent des jetons techniques séparés (`client_credentials`, audience `olivesmart-internal`) avec des portées précises (`access:read`, `dataset:read`, `model:read`, `run:execute`, `result:read`).
   - Les rôles sont additifs et l'accès aux données est systématiquement vérifié par **zone d'étude** :
     - **`ADMIN`** : gère les utilisateurs, les rôles et les autorisations de zones (ne contourne jamais les autorisations de zone).
     - **`AGRONOME`** : consulte les données autorisées, importe des archives satellitaires/météo, lance des analyses V5 et qualifie les alertes.
     - **`LECTEUR`** : consulte les tableaux de bord, cartes, analyses, alertes et exports CSV des zones qui lui sont attribuées.

2. **Gestion immuable des jeux de données**
   - Un jeu de données satellitaires `READY` n'est jamais modifié en place. L'importation de données météorologiques crée une **nouvelle version enrichie** qui référence la version satellitaire parente.
   - Les mesures invalides (nuages, masques QA) ne sont jamais remplacées par zéro : la vue `observation_ml` les expose avec `valid = false` et des indices spectraux à `NULL`.

3. **Pipeline scientifique V5 (Machine Learning & Deep Learning)**
   - Pour chaque pixel et chaque semaine évaluable, `ml-service` applique la référence saisonnière sauvegardée, construit les fenêtres temporelles de 6 semaines et exécute les 4 détecteurs d'anomalies et les 2 prédicteurs NDVI (`XGBoost` avec et sans météo, comparés à la baseline de persistance).
   - Seules les positions répondant aux critères de **priorité soutenue** génèrent des alertes dans `alert-service`.

4. **Qualité logicielle et intégration continue (CI)**
   - Le dépôt inclut un pipeline déclaratif `Jenkinsfile` couvrant les 7 microservices Java : tests automatisés sur bases de test isolées (`*_test_db`), couverture de code **JaCoCo** et analyse statique + Quality Gate **SonarQube**.

---

## Structure du dépôt

```text
OliveSmart/
├── backend/
│   ├── api-gateway/           # Passerelle API (port 8080)
│   ├── config-server/         # Serveur de configuration (port 8888)
│   ├── discovery-server/      # Serveur Eureka (port 8761)
│   ├── auth-service/          # Service d'authentification OAuth2/OIDC (port 8083)
│   ├── observation-service/   # Service observations & cartes GeoJSON (port 8082)
│   ├── analysis-service/      # Service d'orchestration d'analyses (port 8084)
│   ├── alert-service/         # Service de gestion des alertes (port 8086)
│   ├── ml-service/            # Service Python FastAPI V5 (port 8085)
│   └── pom.xml                # POM multi-modules Maven
├── config-repo/               # Fichiers de configuration centralisés (YAML)
├── frontend/                  # Application web React + TypeScript + Leaflet (port 5173)
├── infrastructure/
│   └── scripts/               # Scripts PowerShell de démarrage, arrêt, BDD et CI
├── docs/                      # Documentation technique et captures d'écran (`screenshots/`)
├── compose.yaml               # Infrastructure Docker (PostgreSQL/PostGIS + RabbitMQ)
├── Jenkinsfile                # Pipeline CI multi-microservices (Maven, JaCoCo, SonarQube)
└── .env.example               # Modèle des variables d'environnement (sans secrets)
```

---

## Comment lancer le projet simplement (Windows PowerShell)

### 1. Prérequis

Avant de démarrer, vérifiez que vous disposez de :
- **Docker Desktop** lancé et actif.
- **Java 21+** installé.
- **Node.js 20+** et **npm** installés.
- L'environnement virtuel Python du service ML (`backend\ml-service\.venv`).
- Un fichier **`.env`** à la racine du projet (copié depuis `.env.example` avec vos identifiants locaux).

> **Important :** ne lancez jamais `docker compose down -v`. Cette commande supprime les volumes PostgreSQL et efface définitivement les 2,9 millions d'observations satellitaires, les données météo, les utilisateurs, les analyses V5 et les alertes.

### 2. Démarrage complet en 2 terminaux

#### Terminal 1 — Démarrer toute l'infrastructure et les 8 microservices backend

Depuis la racine du projet :

```powershell
powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\start-backend.ps1
```

Ce script s'occupe automatiquement de :
1. Démarrer les conteneurs Docker **PostgreSQL/PostGIS** (`5434`) et **RabbitMQ** (`5673`) sans supprimer les données.
2. Synchroniser le dépôt Git local de configuration (`config-repo/`).
3. Lancer les **8 microservices** dans le bon ordre (`config-server` → `discovery-server` → `auth-service` → `observation-service` → `analysis-service` → `alert-service` → `ml-service` → `api-gateway`).
4. Attendre que chaque service soit prêt (`UP`) et enregistré dans Eureka.

**Options utiles :**
- Recompiler les services Java après une modification du code :
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\start-backend.ps1 -Rebuild
  ```
- Économiser de la mémoire RAM si vous ne lancez pas de nouvelles analyses ML en temps réel :
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\start-backend.ps1 -DisableMlWorker
  ```

#### Terminal 2 — Démarrer l'interface web (Frontend)

```powershell
cd frontend
npm install
npm run dev
```

*(La commande `npm install` n'est nécessaire que lors de la première installation ou après une mise à jour de `package.json`.)*

### 3. Accéder à l'application et se connecter

1. Ouvrez **`http://localhost:5173/`** dans votre navigateur.
2. Cliquez sur **Se connecter** (vous êtes redirigé vers la page de connexion via l'API Gateway `http://localhost:8080/login`).
3. Connectez-vous avec le compte administrateur défini dans votre fichier local `.env` (`OLIVE_AUTH_BOOTSTRAP_ADMIN_EMAIL` / `OLIVE_AUTH_BOOTSTRAP_ADMIN_PASSWORD`), ou avec un compte `AGRONOME` / `LECTEUR` créé depuis l'onglet **Utilisateurs**.

### 4. Arrêter proprement le projet

1. Dans le **Terminal 2** (Frontend) : appuyez sur `Ctrl + C`.
2. Depuis la racine du projet, arrêtez les 8 microservices backend :
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\stop-backend.ps1
   ```
3. *(Optionnel)* Arrêtez les conteneurs Docker en conservant toutes les données :
   ```powershell
   docker compose stop
   ```

---

## Récapitulatif des ports et accès

| Composant | Adresse locale | Remarque |
|---|---|---|
| **Application Web (Frontend)** | `http://localhost:5173` | Point d'accès principal utilisateur |
| **API Gateway** | `http://localhost:8080` | Point d'entrée unique des API et OAuth2 |
| **Tableau de bord Eureka** | `http://127.0.0.1:8761` | Identifiants dans `.env` (`OLIVE_EUREKA_*`) |
| **Config Server** | `http://127.0.0.1:8888` | Dépôt Git local de configuration |
| **Interface RabbitMQ** | `http://127.0.0.1:15673` | Identifiants dans `.env` (`OLIVE_RABBIT_*`) |
| **PostgreSQL + PostGIS** | `127.0.0.1:5434` | Bases : `auth_db`, `observation_db`, `analysis_db`, `alert_db` |
| **Services internes** | `8082` (Observation), `8083` (Auth), `8084` (Analysis), `8085` (ML), `8086` (Alert) | Accessibles en interne derrière la Gateway |

---

## Lancer les tests automatisés

- **Microservices Java** (dans le dossier du service souhaité, après chargement des variables `.env` pour les tests de base isolée `*_test_db`) :
  ```powershell
  .\mvnw.cmd -B clean verify
  ```
- **Service ML Python** :
  ```powershell
  cd backend\ml-service
  .\.venv\Scripts\pytest.exe
  ```
- **Frontend (vérification TypeScript et tests unitaires)** :
  ```powershell
  cd frontend
  npm run typecheck
  npm test
  ```

---

## Dépannage rapide

- **Consulter les journaux (logs) :** tous les journaux des services backend sont enregistrés dans `logs\<nom-du-service>.out.log` et `logs\<nom-du-service>.err.log`.
- **Modification d'un fichier dans `config-repo/` :** resynchronisez la configuration avant de relancer le backend :
  ```powershell
  powershell -ExecutionPolicy Bypass -File .\infrastructure\scripts\init-config-repo.ps1
  ```
- **Erreur `403` sur `/login` après un redémarrage du backend :** fermez l'ancien onglet `/login` et revenez sur `http://localhost:5173/` pour repartir avec une session et un jeton CSRF neufs.
- **Port déjà occupé :** exécutez `stop-backend.ps1` avant de relancer `start-backend.ps1`.

---

## Auteurs

- **Youssef Ghafir**
- **Zaid Missa**
