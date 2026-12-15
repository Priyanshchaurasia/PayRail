# ---- Build stage: compile and package the jar with Maven ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline        # cached layer: only re-runs when pom.xml changes
COPY src ./src
RUN mvn -B -q package -DskipTests          # tests run in CI / locally against Postgres

# ---- Run stage: small JRE image with just the jar ----
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 1001 payrail     # don't run as root
COPY --from=build /app/target/payrail-*.jar app.jar
USER payrail
EXPOSE 8080
# UTC everywhere; MaxRAMPercentage keeps the JVM inside small free-tier containers
ENTRYPOINT ["java", "-Duser.timezone=UTC", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
