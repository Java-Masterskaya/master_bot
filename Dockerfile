FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

# 1. Сначала только файлы, описывающие зависимости — этот слой кэшируется,
#    пока не изменятся build.gradle.kts / settings.gradle.kts / gradle/
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle ./gradle

# 2. Скачиваем зависимости отдельным слоем.
#    --mount=type=cache сохраняет ~/.gradle между сборками (BuildKit).
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon dependencies --write-locks || true

# 3. Только теперь копируем исходники — их изменение не инвалидирует кэш зависимостей
COPY src ./src

# 4. Сборка использует уже скачанные зависимости
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon bootJar

FROM eclipse-temurin:21-jre
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /app/build/libs/*-SNAPSHOT.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
