FROM node:24.13.0-bookworm-slim AS web
WORKDIR /src/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --ignore-scripts --no-audit --no-fund
COPY frontend/ ./
RUN npm run lint && npm run build

FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml ./
COPY src/ ./src/
COPY --from=web /src/frontend/dist/ ./frontend/dist/
RUN mvn -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:21.0.11_10-jre-noble AS extract
WORKDIR /extract
COPY --from=build /src/target/dellivery-0.1.0-SNAPSHOT.jar /extract/dellivery.jar
RUN java -Djarmode=tools -jar /extract/dellivery.jar extract --destination /extract/app

FROM eclipse-temurin:21.0.11_10-jre-noble
WORKDIR /app
RUN groupadd --system dellivery && useradd --system --gid dellivery --home-dir /app dellivery \
    && mkdir /app/.runtime && chown -R dellivery:dellivery /app
COPY --from=extract --chown=dellivery:dellivery /extract/app/ /app/
USER dellivery
# Secret-free, DB-free AppCDS training run with fixed heap mode matching runtime (512 MiB container).
RUN (java -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Xmx256m -XX:ActiveProcessorCount=1 \
    -XX:ArchiveClassesAtExit=/app/app.jsa \
    -Dspring.context.exit=onRefresh \
    -Dspring.profiles.active=cds-train \
    -Dspring.flyway.enabled=false \
    -Dspring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration \
    -jar /app/dellivery.jar || true) \
    && test -s /app/app.jsa
EXPOSE 8080
HEALTHCHECK --interval=20s --timeout=8s --start-period=150s CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080; printf "GET /actuator/health/readiness HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n" >&3; read -r status <&3; [[ "$status" == *" 200 "* ]]'
ENTRYPOINT ["java","-XX:TieredStopAtLevel=1","-XX:+UseSerialGC","-Xmx256m","-XX:ActiveProcessorCount=1","-Xshare:auto","-XX:SharedArchiveFile=/app/app.jsa","-XX:+ExitOnOutOfMemoryError","-jar","/app/dellivery.jar"]
