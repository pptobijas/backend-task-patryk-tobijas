ARG TEMURIN_VERSION=25.0.5.1_2

FROM eclipse-temurin:${TEMURIN_VERSION}-jdk-alpine AS build
WORKDIR /workspace
COPY mvnw pom.xml ./
COPY .mvn/ .mvn/
COPY src/main/ src/main/
RUN --mount=type=cache,target=/root/.m2 ./mvnw --batch-mode --no-transfer-progress package \
 && java -Djarmode=tools -jar target/*.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:${TEMURIN_VERSION}-jre-alpine
ARG APP_UID=10001
ARG APP_GID=10001
ENV SERVER_PORT=8080
RUN addgroup -S -g ${APP_GID} app && adduser -S -D -H -u ${APP_UID} -G app -s /sbin/nologin app
WORKDIR /app
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./
USER ${APP_UID}:${APP_GID}
EXPOSE ${SERVER_PORT}
HEALTHCHECK --interval=30s --timeout=3s --start-period=30s --start-interval=5s --retries=3 \
  CMD wget -q -O /dev/null http://127.0.0.1:${SERVER_PORT}/actuator/health/liveness || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "org.springframework.boot.loader.launch.JarLauncher"]
