#   target dev  -> for compose local
#   (default)  -> image prod light, only have JRE and file jar
# JAVA_VERSION = <java.version> trong pom.xml.
ARG JAVA_VERSION=21

# ---------- DEV ----------
FROM eclipse-temurin:${JAVA_VERSION}-jdk AS dev
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
COPY src/ src/
COPY scripts/entrypoint.sh /usr/local/bin/entrypoint.sh
RUN sed -i 's/\r$//' /usr/local/bin/entrypoint.sh && chmod +x /usr/local/bin/entrypoint.sh
EXPOSE 8080 8081
ENTRYPOINT ["entrypoint.sh"]

# ---------- BUILD (prod) ----------
FROM eclipse-temurin:${JAVA_VERSION}-jdk AS build
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q dependency:go-offline
COPY src/ src/
# Cache Maven
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q -DskipTests package

# ---------- RUNTIME ----------
FROM eclipse-temurin:${JAVA_VERSION}-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /src/target/*.jar app.jar
USER app
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]