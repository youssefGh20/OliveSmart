# OliveSmart Spring Cloud Config Server (Git-backed, Java 21 + Spring Boot 4.2.1 + Spring Cloud 2026.0.1)
FROM maven:3.9.9-eclipse-temurin-21-alpine AS build

WORKDIR /workspace
COPY backend/config-server/pom.xml .
COPY backend/config-server/src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre-alpine

ENV SERVER_PORT=8888 \
    SERVER_ADDRESS=0.0.0.0 \
    OLIVE_CONFIG_GIT_URI=file:///var/olivesmart/config-repo-git \
    JAVA_OPTS="-Xms128m -Xmx384m"

WORKDIR /app

RUN apk add --no-cache git wget \
    && addgroup -g 10001 olivesmart \
    && adduser -u 10001 -G olivesmart -D olivesmart \
    && mkdir -p /var/olivesmart/config-repo-src /var/olivesmart/config-repo-git

COPY --from=build /workspace/target/config-server-*.jar /app/config-server.jar
COPY config-repo/*.yml /var/olivesmart/config-repo-src/
RUN chown -R olivesmart:olivesmart /app /var/olivesmart

USER olivesmart

EXPOSE 8888

HEALTHCHECK --interval=15s --timeout=5s --start-period=25s --retries=5 \
    CMD wget -q -O - http://127.0.0.1:8888/actuator/health | grep -q '"status":"UP"' || exit 1

# Initialize a local Git commit from /var/olivesmart/config-repo-src (supports bind-mounted updates on restart)
ENTRYPOINT ["sh", "-c", "cp -f /var/olivesmart/config-repo-src/*.yml /var/olivesmart/config-repo-git/ && cd /var/olivesmart/config-repo-git && if [ ! -d .git ]; then git init -b main && git config user.name 'OliveSmart Config' && git config user.email 'config@olivesmart.local'; fi && git add -A && (git diff --cached --quiet || git commit -m 'Sync config-repo') && cd /app && exec java $JAVA_OPTS -jar /app/config-server.jar"]
