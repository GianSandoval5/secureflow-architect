FROM node:24-bookworm-slim@sha256:57701ab7c5e907b8a28c043c4ae5dad66156fc2016bc05602f07d688cf2c0202 AS web
WORKDIR /web
COPY frontend/package*.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /service
COPY pom.xml ./
COPY src/ src/
COPY --from=web /web/dist/ src/main/resources/static/
RUN mvn -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
# Install the current signed security updates for the pinned Alpine release.
RUN apk upgrade --no-cache
WORKDIR /app
COPY --from=build /service/target/secureflow-*.jar app.jar
USER 10001:10001
EXPOSE 8080
HEALTHCHECK --start-period=60s --interval=15s --timeout=5s --retries=3 \
  CMD ["wget", "-q", "-O", "/dev/null", "http://127.0.0.1:8080/actuator/health"]
ENTRYPOINT ["java","-jar","app.jar"]
