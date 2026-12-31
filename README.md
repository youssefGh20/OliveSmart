# OliveSmart

*Suivre la vigueur des oliviers, repérer les baisses inhabituelles et préparer les visites de terrain.*

**EMSI Maroc · Projet OLV-4 · Microservices et deep learning · 2026–2027**

Français · [English](README.en.md)

## Présentation

Où commencer une inspection quand une oliveraie compte des milliers de points de mesure ? OliveSmart compare chaque pixel Sentinel-2 à son propre historique saisonnier. Une carte permet à l’agronome de localiser une baisse, de consulter les scores qui l’expliquent et de consigner son avis après une visite.

L’étude couvre **11 173 pixels** de 20 m × 20 m autour de Meknès, de 2020 à 2024. Sur 2 904 979 observations hebdomadaires, 2 128 814 passent les contrôles de qualité. La démonstration utilise ces données historiques.

## Pourquoi OliveSmart ?

### Suivre chaque pixel

Une moyenne sur toute la parcelle peut masquer une baisse locale. La carte permet de passer de la vue d’ensemble à l’historique d’un pixel et de consulter quatre indices de végétation et d’eau, NDVI, NDRE, NDWI et SAVI.

### Tenir compte des nuages et des saisons

Chaque fenêtre couvre six semaines. Si la mesure cible manque ou si moins de trois semaines sont valides, le système s’abstient. Les observations invalides apparaissent comme des lacunes dans les séries.

### Choisir les zones à inspecter

Sept détecteurs représentent six familles de votes. Les deux variantes de XGBoost partagent une voix. Le pixel doit réunir au moins trois voix et avoir au moins trois voisins en consensus dans un rayon de 30 m. Deux semaines consécutives répondant à ces critères donnent une **priorité soutenue**. Une abstention interrompt la série.

### Retrouver l’origine d’une alerte

Chaque alerte conserve le pixel, la semaine et l’analyse d’origine. L’agronome peut la confirmer, la rejeter ou laisser la décision en attente d’informations. Une confirmation demande une date d’inspection, une référence de preuve et un commentaire.

### Lancer une analyse en arrière-plan

Le navigateur reçoit un identifiant de suivi. RabbitMQ transmet la demande au service Python, qui renvoie les résultats par lots. L’utilisateur peut quitter la page et retrouver l’exécution dans **Analyses**.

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

## Architecture logicielle

![Les huit services OliveSmart, la passerelle, les bases PostgreSQL et les flux RabbitMQ](docs/olivesmart/figures/architecture.png)

| Composant | Port | Rôle |
| --- | --- | --- |
| `api-gateway` | 8080 | Achemine les requêtes du client React et applique les contrôles d’accès. |
| `auth-service` | 8083 | Gère les comptes, les rôles, les jetons et les droits par zone. |
| `observation-service` | 8082 | Importe et versionne les observations, la météo et les statistiques. |
| `analysis-service` | 8084 | Planifie les calculs et conserve les scores, les prévisions et les métriques. |
| `ml-service` | 8085 | Exécute les modèles V5 en Python et calcule le consensus. |
| `alert-service` | 8086 | Enregistre les priorités et l’historique des avis. |
| `discovery-server` | 8761 | Répertorie les instances des services Spring avec Eureka. |
| `config-server` | 8888 | Distribue la configuration Spring par environnement. |

Le [diagramme de séquence](docs/olivesmart/figures/sequence.png) suit une demande depuis le navigateur jusqu’aux alertes. Les appels REST servent aux consultations et aux transferts de lots. Les événements `analysis.requested.v1` et `analysis.completed.v1` déclenchent respectivement le calcul et la création des alertes.

## Sommaire

- [Présentation](#présentation)
- [Architecture logicielle](#architecture-logicielle)
- [Documentation de l’API](#documentation-de-lapi)
- [Vidéo de démonstration](#vidéo-de-démonstration)
- [Captures d’écran](#captures-décran)
- [Démarrage](#démarrage)
  - [Prérequis](#prérequis)
  - [Installation](#installation)
- [Utilisation](#utilisation)
- [Étude de deep learning](#étude-de-deep-learning)
- [Tests et intégration continue](#tests-et-intégration-continue)
- [Documents](#documents)
- [Contribuer](#contribuer)
- [Contact](#contact)
- [Licence](#licence)

---

## Documentation de l’API

La passerelle expose les routes métier sous `http://localhost:8080/api/v1`. Les appels nécessitent un jeton d’accès OAuth 2.0. Le rôle et les droits sur la zone sont contrôlés côté serveur.

| Méthode et chemin relatif | Résultat |
| --- | --- |
| `GET /me` | Consulter son profil. |
| `GET /areas` | Lister les zones autorisées. |
| `GET /datasets/{id}/stats` | Vérifier la qualité et la couverture. |
| `POST /imports` | Importer une archive satellitaire. |
| `POST /datasets/{id}/weather-imports` | Créer une version enrichie par la météo. |
| `GET /observations/map` | Afficher une couche pour une semaine. |
| `GET /pixels/{id}/series` | Retrouver les mesures d’un pixel. |
| `GET /models` | Consulter le catalogue de modèles. |
| `POST /analyses` | Lancer un calcul avec un en-tête `Idempotency-Key`. |
| `GET /analyses/{id}` | Suivre l’avancement. |
| `GET /analyses/{id}/map` | Afficher les résultats géographiques. |
| `GET /analyses/{id}/metrics` | Comparer les méthodes par période et partition. |
| `GET /alerts` | Filtrer les alertes. |
| `PATCH /alerts/{id}/review` | Enregistrer un avis avec `expectedRevision`. |
| `GET /alerts/export` | Exporter la sélection au format CSV. |

Exemple de lecture dans PowerShell avec un jeton valide fourni à la session via `OLIVE_ACCESS_TOKEN`.

```powershell
$headers = @{ Authorization = "Bearer $env:OLIVE_ACCESS_TOKEN" }
Invoke-RestMethod -Method Get -Uri "http://localhost:8080/api/v1/models" -Headers $headers
```

### Vidéo de démonstration

[![Aperçu vidéo d’OliveSmart — cliquez pour ouvrir la démonstration](docs/olivesmart/figures/dashboard-run-stats.jpg)](docs/olivesmart/figures/demo.mp4)

> [Ouvrir la vidéo de démonstration (`docs/olivesmart/figures/demo.mp4` · 1 min 18)](docs/olivesmart/figures/demo.mp4)

### Captures d’écran

#### Tableau de bord et historique des analyses

![Tableau de bord et historique des analyses](docs/olivesmart/figures/dashboard-run-stats.jpg)

#### Carte de Meknès et détail des sept scores pour un pixel

![Carte de Meknès et détail des sept scores pour un pixel](docs/olivesmart/figures/pixel-detection.jpg)

#### Prévision du NDVI et taux de signalement par détecteur

![Prévision du NDVI et taux de signalement par détecteur](docs/olivesmart/figures/model-comparison-adjustment.jpg)

#### Alertes de la semaine du 23 décembre 2024

![Alertes de la semaine du 23 décembre 2024](docs/olivesmart/figures/alerts-date-filter.jpg)

Fonds de carte © [contributeurs OpenStreetMap](https://www.openstreetmap.org/copyright).

---

## Démarrage

### Prérequis

- Windows avec PowerShell, Git et Docker Desktop avec Compose v2.
- JDK 21, Python avec `venv` et Node.js 20 avec npm.
- Dépôt de l’application OliveSmart et paramètres locaux. Les fichiers de documentation seuls ne permettent pas de lancer les services.
- Pour reproduire l’étude de Meknès, prévoir `olive_data.zip` et les artefacts V5 associés à la version du service ML.

### Installation

Ouvrez PowerShell à la racine du dépôt, dans le dossier contenant `compose.yaml`. Si votre environnement est déjà configuré, passez directement à [Utilisation](#utilisation).

**1. Préparer les deux fichiers de configuration**

```powershell
if (-not (Test-Path .\.env)) { Copy-Item .\.env.example .\.env }
if (-not (Test-Path .\frontend\.env)) { Copy-Item .\frontend\.env.example .\frontend\.env }
```

Renseignez les secrets dans le `.env` racine avant de démarrer PostgreSQL. Le frontend utilise `http://localhost:8080` comme passerelle et `http://localhost:5173/auth/callback` comme URL de retour OAuth. Gardez les mots de passe et le fichier `secrets/auth-jwt.p12` hors de Git.

**2. Démarrer les dépendances et initialiser les services**

```powershell
docker compose up -d postgres rabbitmq
docker compose ps
```

Une fois PostgreSQL et RabbitMQ prêts, exécutez les scripts du dépôt.

```powershell
.\infrastructure\scripts\provision-auth-db.ps1
.\infrastructure\scripts\provision-analysis-db.ps1
.\infrastructure\scripts\provision-alert-db.ps1
.\infrastructure\scripts\generate-auth-keystore.ps1
.\infrastructure\scripts\init-config-repo.ps1
```

**3. Installer les dépendances Python et React**

```powershell
python -m venv .\backend\ml-service\.venv
.\backend\ml-service\.venv\Scripts\python.exe -m pip install -r .\backend\ml-service\requirements.txt
npm --prefix .\frontend install
```

Préparez ensuite les poids et paramètres dans `backend/ml-service/artifacts/v5/`. Suivez les instructions de `backend/ml-service/README.md` pour fournir l’archive de confiance `olive_results_v5.zip` au script `infrastructure/scripts/extract-v5-artifacts.ps1` et vérifier ses empreintes.

## Utilisation

**Terminal 1 · Backend**

```powershell
docker compose up -d postgres rabbitmq
.\infrastructure\scripts\start-backend.ps1 -Rebuild
```

**Terminal 2 · Interface React**, depuis la racine du dépôt

```powershell
Set-Location .\frontend
npm run dev
```

Ouvrez [OliveSmart](http://localhost:5173). Pour la démonstration, utilisez un compte `AGRONOME` habilité à accéder à Meknès.

1. Dans **Jeux de données**, sélectionnez la version Sentinel-2 enrichie par la météo. Sur une base vide, importez d’abord l’archive satellite puis le [CSV météo](docs/olivesmart/resultats/weather_daily.csv).
2. Dans **Analyses**, ouvrez une exécution V5 terminée ou lancez une analyse de 2024, semaines 6 à 52.
3. Dans **Cartographie**, sélectionnez **Analyse V5 → S16 · 15/04/2024**. Cliquez sur un pixel rouge pour consulter les votes.
4. Dans **Alertes**, sélectionnez la même exécution et filtrez par semaine. Réservez les confirmations aux inspections documentées.

**Arrêt sans perte des données**

Arrêtez le frontend avec `Ctrl+C` puis exécutez ces commandes depuis la racine du dépôt.

```powershell
.\infrastructure\scripts\stop-backend.ps1
docker compose stop postgres rabbitmq
```

> **Attention** — `docker compose down -v` supprime les volumes du projet et peut effacer les observations, les utilisateurs et les analyses.

---

## Étude de deep learning

### Prévoir le NDVI

L’étude V5 utilise 2020–2021 comme référence saisonnière, 2022 pour le réglage, 2023 pour calibrer les seuils et 2024 pour l’évaluation rétrospective. Les résultats ci-dessous portent sur **53 954 fenêtres de la réserve spatiale** en 2024. Une erreur plus faible indique une meilleure prévision.

| Prédicteur | MAE | RMSE |
| --- | --- | --- |
| **Persistance** | **0,04316** | **0,06489** |
| XGBoost avec météo | 0,06309 | 0,08467 |
| XGBoost sans météo | 0,06333 | 0,08667 |
| Médiane saisonnière | 0,07271 | 0,09830 |

La persistance reprend la dernière valeur valide des cinq semaines précédentes. Elle obtient ici la plus faible erreur de prévision. Elle ne participe pas au vote des détecteurs.

### Détecter les changements

La V5 compare le z-score saisonnier, Isolation Forest, One-Class SVM, deux autoencodeurs (dense et LSTM) et deux régressions XGBoost (avec et sans météo). Les seuils sont fixés au 95ᵉ percentile des scores de 2023 dans la zone d’ajustement.

- **420 475** fenêtres évaluables sur 525 131 positions entre les semaines 6 et 52 de 2024.
- **17 820** priorités soutenues sur la période. Un pixel peut être compté plusieurs semaines.
- **2 926** pixels prioritaires la semaine du 15 avril, soit **117,04 ha** sur la grille nominale.

Les alertes désignent des zones à vérifier. Sans observations de terrain indépendantes, leur fréquence ne mesure pas la précision d’un diagnostic.

### Reproduire l’étude dans Google Colab

1. Téléchargez le [notebook V5](docs/olivesmart/documents/OliveSmart_V5.ipynb) et importez-le dans [Google Colab](https://colab.research.google.com/).
2. Dans le panneau **Fichiers**, déposez l’archive source sous `/content/olive_data.zip`. Le notebook lit les fichiers `olive_pixels_*.csv` et ignore `olive_weeks_log.csv`.
3. Pour réutiliser la météo de référence, déposez aussi [weather_daily.csv](docs/olivesmart/resultats/weather_daily.csv) et réglez `WEATHER_CSV` sur `'/content/weather_daily.csv'`.
4. Exécutez les cellules dans l’ordre et récupérez `olive_results_v5.zip`. Comparez les sorties aux [résultats de référence](docs/olivesmart/resultats/).

## Tests et intégration continue

Jenkins fonctionne sur [le poste Windows](http://localhost:8090) et [SonarQube](http://localhost:9000) dans Docker. Le pipeline `OliveSmart-CI` récupère la révision Git, vérifie l’environnement, exécute les tests Maven, collecte les rapports JaCoCo puis lance l’analyse SonarQube et consulte le *Quality Gate*.

La [campagne Java du 23 décembre 2026](docs/olivesmart/resultats/resultats_tests_jacoco.csv) compte **96 tests réussis** sur sept services et **77,8 %** de couverture des lignes (3 940 sur 5 063). Ce relevé exclut Python et React.

Exemples de tests locaux depuis la racine du projet, avec les bases de test et les variables d’environnement configurées.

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

| Document | Liens |
| --- | --- |
| Rapport final | [Article de huit pages](docs/olivesmart/documents/rapport.pdf) |
| Étude scientifique | [PDF](docs/olivesmart/documents/etude-ia.pdf) · [Notebook V5](docs/olivesmart/documents/OliveSmart_V5.ipynb) |
| Architecture | [Microservices](docs/olivesmart/figures/architecture.png) · [Séquence](docs/olivesmart/figures/sequence.png) |
| Résultats V5 | [Prévisions](docs/olivesmart/resultats/xgb_regression_metrics.csv) · [Détecteurs](docs/olivesmart/resultats/comparison.csv) · [Seuils](docs/olivesmart/resultats/thresholds.csv) |
| Validation | [Injections simulées](docs/olivesmart/resultats/synthetic.csv) · [Bilan hebdomadaire](docs/olivesmart/resultats/spatial_weekly_summary.csv) |

## Contribuer

Créez une branche à partir de votre fork, ajoutez les tests associés et ouvrez une pull request. Pour une modification de V5, indiquez le jeu de données, les semaines et la partition utilisés pour la comparaison.

## Contact

**Youssef Ghafir** · **Zaid Missa**  
École Marocaine des Sciences de l’Ingénieur (EMSI), Maroc

Pour signaler un problème, ouvrez une *issue* dans le dépôt avec les étapes de reproduction. Retirez les jetons et les identifiants des journaux avant de les joindre.

## Licence

La licence du code reste à préciser. Les données Sentinel-2 (Copernicus), les données météo ERA5 obtenues via Open-Meteo et les fonds OpenStreetMap conservent leurs conditions d’utilisation respectives.

---

*OliveSmart · Suivi satellitaire des oliveraies de Meknès*
