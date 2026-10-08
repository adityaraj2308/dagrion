FROM gradle:8.14-jdk21 AS build
WORKDIR /src
COPY settings.gradle build.gradle ./
COPY backend backend
COPY workers workers
COPY sdk sdk
COPY infra/Healthcheck.java /tmp/Healthcheck.java
RUN mkdir /health && javac -d /health /tmp/Healthcheck.java
RUN gradle --no-daemon :backend:bootJar :workers:java:bootJar
FROM eclipse-temurin:21-jre AS backend
WORKDIR /app
COPY --from=build /src/backend/build/libs/*.jar /app/app.jar
COPY --from=build /health /app/health
USER 10001
ENTRYPOINT ["java","-jar","/app/app.jar"]
FROM eclipse-temurin:21-jre AS worker
WORKDIR /app
COPY --from=build /src/workers/java/build/libs/*.jar /app/app.jar
USER 10001
ENTRYPOINT ["java","-jar","/app/app.jar"]
