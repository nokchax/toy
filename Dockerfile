# syntax=docker/dockerfile:1
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle gradle
COPY common common
COPY crawl-core crawl-core
COPY bot bot
COPY crawler crawler
COPY internal internal
COPY external external
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew bootJar --no-daemon -q

FROM eclipse-temurin:25-jre
ARG APP
ENV TZ=Asia/Seoul
WORKDIR /app
# /app/logs: 파일 로그. compose 의 logs 볼륨이 처음 만들어질 때 이 소유자(toy)를 그대로 받는다
RUN useradd --system --uid 1001 toy && mkdir -p /app/logs && chown toy /app/logs
COPY --from=build /src/${APP}/build/libs/${APP}-*.jar app.jar
USER toy
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
