# syntax=docker/dockerfile:1
# Two images from one build (compose.prod.yaml):
#   api     the Spring Boot API serving the web app, as an unprivileged user
#   ingest  the ingest command line for migrate, promote and refresh on the server
# Build: docker build --target api -t cs2ql-api .

FROM node:24-alpine AS web
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
# The site's address for link previews (compose.prod.yaml passes https://<domain>); empty keeps URLs relative.
ARG CS2QL_PUBLIC_URL=""
RUN npm test && CS2QL_PUBLIC_URL="$CS2QL_PUBLIC_URL" npm run build

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
COPY --from=web /web/dist /web-dist
RUN chmod +x gradlew \
 && ./gradlew --no-daemon --console=plain :api:bootJar :ingest:installDist -PwebDist=/web-dist

FROM eclipse-temurin:21-jre AS api
RUN useradd --system --uid 10001 --no-create-home cs2ql
COPY --from=build /src/api/build/libs/api.jar /tmp/api.jar
# Faster cold starts for scale-to-zero hosting such as Cloud Run: unpack the jar and record a class-data archive from a
# training start that stops once the context is ready, without touching the database.
RUN java -Djarmode=tools -jar /tmp/api.jar extract --destination /app/api && rm /tmp/api.jar  && java -XX:ArchiveClassesAtExit=/app/api.jsa -Dspring.context.exit=onRefresh -jar /app/api/api.jar
USER cs2ql
EXPOSE 8080
ENTRYPOINT ["java", "-XX:SharedArchiveFile=/app/api.jsa", "-XX:MaxRAMPercentage=70", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/api/api.jar"]

FROM eclipse-temurin:21-jre AS ingest
RUN useradd --system --uid 10001 --create-home cs2ql
COPY --from=build /src/ingest/build/install/ingest /app/ingest
WORKDIR /work
RUN chown cs2ql /work
USER cs2ql
ENTRYPOINT ["/app/ingest/bin/ingest"]
