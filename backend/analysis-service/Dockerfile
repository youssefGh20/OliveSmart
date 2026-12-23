# OliveSmart Analysis Service (Java 21 + Spring Boot 4.2.1)
FROM maven:3.9.9-eclipse-temurin-21-alpine AS build

WORKDIR /workspace
COPY pom.xml .
COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre-alpine

ENV SERVER_PORT=8084 \
    SERVER_ADDRESS=0.0.0.0 \
    JAVA_OPTS="-Xms128m -Xmx512m"

WORKDIR /app

RUN addgroup -g 10001 olivesmart \
    && adduser -u 10001 -G olivesmart -D olivesmart

COPY --from=build /workspace/target/analysis-service-*.jar /app/analysis-service.jar
RUN chown -R olivesmart:olivesmart /app

USER olivesmart

EXPOSE 8084

HEALTHCHECK --interval=20s --timeout=5s --start-period=30s --retries=5 \
    CMD wget -q -O - http://127.0.0.1:8084/actuator/health | grep -q '"status":"UP"' || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/analysis-service.jar"]
