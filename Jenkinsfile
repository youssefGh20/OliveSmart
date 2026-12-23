// OliveSmart — Phase 10.5 Multi-Microservice Jenkins Declarative CI Pipeline
// Host: Windows native Jenkins (http://localhost:8090) + Docker SonarQube (http://localhost:9000)
// Supports both local Git SCM checkout and future GitHub SCM checkout without modification.

def getMicroservices() {
    return [
        [dir: 'config-server',       projectKey: 'olivesmart-config-server',       projectName: 'OliveSmart Config Server',       tokenCredId: 'sonar-config-token'],
        [dir: 'discovery-server',    projectKey: 'olivesmart-discovery-server',    projectName: 'OliveSmart Discovery Server',    tokenCredId: 'sonar-discovery-token'],
        [dir: 'auth-service',        projectKey: 'olivesmart-auth-service',        projectName: 'OliveSmart Auth Service',        tokenCredId: 'sonar-auth-token'],
        [dir: 'observation-service', projectKey: 'OliveSmart-Observation-Service', projectName: 'OliveSmart Observation Service', tokenCredId: 'sonar-observation-token'],
        [dir: 'analysis-service',    projectKey: 'olivesmart-analysis-service',    projectName: 'OliveSmart Analysis Service',    tokenCredId: 'sonar-analysis-token'],
        [dir: 'alert-service',       projectKey: 'olivesmart-alert-service',       projectName: 'OliveSmart Alert Service',       tokenCredId: 'sonar-alert-token'],
        [dir: 'api-gateway',         projectKey: 'olivesmart-api-gateway',         projectName: 'OliveSmart API Gateway',         tokenCredId: 'sonar-gateway-token']
    ]
}

pipeline {
    agent any

    options {
        // Prevent concurrent executions that would contend on shared test DBs & RabbitMQ test queues
        disableConcurrentBuilds()
        // Explicit checkout in Stage 1 avoids duplicate checkout
        skipDefaultCheckout(true)
        timestamps()
        timeout(time: 45, unit: 'MINUTES')
        buildDiscarder(logRotator(numToKeepStr: '20', artifactNumToKeepStr: '10'))
    }

    parameters {
        choice(
            name: 'CHECKOUT_MODE',
            choices: ['local', 'scm'],
            description: 'Use "local" to clone from the trusted local repository (git clone --no-local) without enabling ALLOW_LOCAL_CHECKOUT; switch to "scm" for future remote GitHub SCM checkouts.'
        )
        string(
            name: 'GIT_BRANCH',
            defaultValue: 'main',
            description: 'Branch to clone when CHECKOUT_MODE is "local" (ignored when CHECKOUT_MODE is "scm").'
        )
    }

    environment {
        // Trusted local repository used when CHECKOUT_MODE=local (never mutated by CI)
        LOCAL_GIT_REPO           = 'C:/Users/LENOVO/Desktop/OliveSmart'

        // Non-sensitive test infrastructure configuration (strictly isolated test DBs & queues)
        OLIVE_RABBIT_HOST        = '127.0.0.1'
        OLIVE_RABBIT_PORT        = '5673'
        OLIVE_RABBIT_USER        = 'olivesmart'
        OLIVE_AUTH_KEY_ALIAS     = 'olivesmart-auth-jwt'
        MAVEN_OPTS               = '-Xms128m -Xmx512m'
        SONAR_SERVER_NAME        = 'SonarQube-OliveSmart'
        SONAR_QG_TIMEOUT_SECONDS = '300'

        // Secret credentials managed exclusively in Jenkins Credentials Store (never hardcoded)
        OLIVE_DB_PASSWORD            = credentials('olive-db-password')
        OLIVE_AUTH_DB_PASSWORD       = credentials('olive-auth-db-password')
        OLIVE_AUTH_KEYSTORE_PASSWORD = credentials('olive-auth-keystore-password')
        OLIVE_ANALYSIS_DB_PASSWORD   = credentials('olive-analysis-db-password')
        OLIVE_ALERT_DB_PASSWORD      = credentials('olive-alert-db-password')
        OLIVE_RABBIT_PASSWORD        = credentials('olive-rabbit-password')
    }

    stages {
        stage('1. Checkout') {
            steps {
                script {
                    def mode = params.CHECKOUT_MODE ?: 'local'
                    def branch = (params.GIT_BRANCH ?: 'main').trim()

                    if (mode == 'scm') {
                        echo '=== [Stage 1] Checking out from configured remote SCM (GitHub) ==='
                        def scmVars = checkout scm
                        env.GIT_COMMIT_SHA = scmVars?.GIT_COMMIT ?: ''
                        env.GIT_BRANCH_NAME = scmVars?.GIT_BRANCH ?: ''
                    } else {
                        echo "=== [Stage 1] Cloning trusted local Git repository (${env.LOCAL_GIT_REPO}, branch: ${branch}) into Jenkins workspace ==="
                        // Safety check: refuse to clean if workspace somehow points to the source repository itself
                        bat '''
                            @echo off
                            setlocal
                            for %%I in ("%CD%") do set "CUR_DIR=%%~fI"
                            for %%I in ("%LOCAL_GIT_REPO%") do set "SRC_DIR=%%~fI"
                            if /I "%CUR_DIR%"=="%SRC_DIR%" (
                                echo ERROR: Jenkins workspace points directly to the source repository "%SRC_DIR%". Aborting to protect working tree.
                                exit /b 1
                            )
                        '''
                        // Clean ONLY the Jenkins workspace directory before cloning
                        deleteDir()

                        withEnv(["CI_CHECKOUT_BRANCH=${branch}"]) {
                            bat '''
                                @echo off
                                git -c "safe.directory=%LOCAL_GIT_REPO%" clone --no-local --branch "%CI_CHECKOUT_BRANCH%" "%LOCAL_GIT_REPO%" .
                                if errorlevel 1 exit /b %errorlevel%
                            '''
                        }
                    }
                }
                bat '''
                    @echo off
                    echo === Checked Out Revision ===
                    for /f "delims=" %%H in ('git rev-parse HEAD') do echo   Commit : %%H
                    for /f "delims=" %%S in ('git rev-parse --short HEAD') do echo   Short  : %%S
                    for /f "delims=" %%B in ('git rev-parse --abbrev-ref HEAD') do echo   Branch : %%B
                    for /f "delims=" %%M in ('git log -1 --pretty^=%%s') do echo   Message: %%M
                '''
            }
        }

        stage('2. Environment validation') {
            steps {
                powershell '''
                    $ErrorActionPreference = 'Stop'
                    & ./infrastructure/scripts/ci/validate-env.ps1 -SonarUrl 'http://localhost:9000'
                    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
                '''
            }
        }

        stage('3. Build and tests') {
            steps {
                script {
                    def services = getMicroservices()
                    for (int i = 0; i < services.size(); i++) {
                        def svc = services[i]
                        echo "=== [Stage 3] Building and testing ${svc.dir} (${i + 1}/${services.size()}) ==="
                        dir("backend/${svc.dir}") {
                            bat 'mvnw.cmd -B clean verify'
                        }
                    }
                }
            }
        }

        stage('4. Coverage reports') {
            steps {
                powershell '''
                    $ErrorActionPreference = 'Stop'
                    & ./infrastructure/scripts/ci/verify-coverage.ps1
                    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
                '''
                archiveArtifacts(
                    artifacts: 'backend/*/target/site/jacoco/**, ci-reports/coverage-summary.txt',
                    fingerprint: true,
                    onlyIfSuccessful: false
                )
            }
        }

        stage('5. SonarQube analysis') {
            steps {
                withSonarQubeEnv('SonarQube-OliveSmart') {
                    script {
                        def services = getMicroservices()
                        for (int i = 0; i < services.size(); i++) {
                            def svc = services[i]
                            echo "=== [Stage 5] SonarQube analysis for ${svc.dir} -> ${svc.projectKey} (${i + 1}/${services.size()}) ==="
                            withCredentials([
                                string(credentialsId: svc.tokenCredId, variable: 'SONAR_PROJECT_TOKEN')
                            ]) {
                                withEnv([
                                    "CI_SERVICE_DIR=${svc.dir}",
                                    "CI_PROJECT_KEY=${svc.projectKey}",
                                    "CI_PROJECT_NAME=${svc.projectName}"
                                ]) {
                                    powershell '''
                                        $ErrorActionPreference = 'Stop'
                                        & ./infrastructure/scripts/ci/run-sonar-analysis.ps1 `
                                            -ServiceDir $env:CI_SERVICE_DIR `
                                            -ProjectKey $env:CI_PROJECT_KEY `
                                            -ProjectName $env:CI_PROJECT_NAME `
                                            -QualityGateTimeoutSeconds ([int]$env:SONAR_QG_TIMEOUT_SECONDS) `
                                            -DeferQualityGateFailure
                                        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
                                    '''
                                }
                            }
                        }
                    }
                }
            }
        }

        stage('6. Quality Gate') {
            steps {
                powershell '''
                    $ErrorActionPreference = 'Stop'
                    & ./infrastructure/scripts/ci/check-quality-gates.ps1
                    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
                '''
            }
        }
    }

    post {
        always {
            // Publish Surefire & Failsafe JUnit XML reports even when a stage fails
            junit(
                testResults: 'backend/*/target/surefire-reports/TEST-*.xml, backend/*/target/failsafe-reports/TEST-*.xml',
                allowEmptyResults: true
            )
            // Archive any available coverage and Quality Gate summaries (never secrets or .env)
            archiveArtifacts(
                artifacts: 'backend/*/target/site/jacoco/**, ci-reports/*.txt, ci-reports/*.json',
                allowEmptyArchive: true,
                fingerprint: false
            )
            echo "=== Pipeline completed with status: ${currentBuild.currentResult} (Build #${env.BUILD_NUMBER}) ==="
        }
        success {
            echo 'SUCCESS: All 7 OliveSmart microservices compiled, passed all tests, generated JaCoCo coverage, and passed SonarQube Quality Gates.'
        }
        unstable {
            echo 'UNSTABLE: Build completed with test or reporting warnings. Inspect JUnit test reports and archived JaCoCo reports.'
        }
        failure {
            echo 'FAILURE: Pipeline failed. Inspect console logs, JUnit test results, archived JaCoCo coverage reports, and ci-reports/quality-gate-summary.txt.'
        }
        aborted {
            echo 'ABORTED: Pipeline execution was aborted before completion.'
        }
    }
}
