# Build multi-stage para os dois serviços Java (blockchain-node e web-app).
# O módulo a empacotar é escolhido pelo argumento MODULE (definido no docker-compose.yml).

# ---------- etapa 1: compilação com Maven ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY blockchain-core ./blockchain-core
COPY blockchain-node ./blockchain-node
COPY web-app ./web-app
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package

# ---------- etapa 2: imagem final só com o JRE ----------
FROM eclipse-temurin:21-jre-alpine
ARG MODULE
RUN addgroup -S app && adduser -S app -G app \
 && mkdir -p /data && chown app:app /data
WORKDIR /app
COPY --from=build /src/${MODULE}/target/${MODULE}.jar app.jar
USER app
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
