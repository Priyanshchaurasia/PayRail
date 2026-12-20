# ---- Build stage: compile and package the jar with Maven ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline        # cached layer: only re-runs when pom.xml changes
COPY src ./src
RUN mvn -B -q package -DskipTests          # tests run in CI / locally against Postgres
# Unpack the fat jar, which starts faster and lets the next stage build a class archive
RUN java -Djarmode=tools -jar target/payrail-0.1.0.jar extract --destination extracted

# ---- Run stage: small JRE image with just the app ----
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 1001 payrail && chown payrail /app     # don't run as root
COPY --from=build --chown=payrail /app/extracted/ ./
USER payrail
# C1-only JIT and the serial GC use less CPU and memory, which suits a tiny free-tier server.
# MaxRAMPercentage leaves room for Java's non-heap memory. UTC everywhere.
ENV JAVA_TOOL_OPTIONS="-Duser.timezone=UTC -XX:MaxRAMPercentage=50 -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
# Training run: start the app once without a database and save its loaded classes (AppCDS),
# so the real start doesn't have to load and verify thousands of classes again.
RUN java -XX:ArchiveClassesAtExit=app.jsa -Dspring.context.exit=onRefresh \
      -Dspring.flyway.enabled=false -Dspring.jpa.hibernate.ddl-auto=none \
      -Dspring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect \
      -Dspring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false \
      -jar payrail-0.1.0.jar
EXPOSE 8080
ENTRYPOINT ["java", "-XX:SharedArchiveFile=app.jsa", "-jar", "payrail-0.1.0.jar"]
