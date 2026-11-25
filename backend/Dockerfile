FROM eclipse-temurin:21-jre-jammy AS runtime-base
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app

FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY . .
RUN --mount=type=cache,id=orderflow-maven,target=/root/.m2,sharing=locked mvn -B -ntp -DskipTests package

FROM runtime-base
ARG SERVICE
COPY --from=build /workspace/${SERVICE}/target/${SERVICE}.jar /app/service.jar
USER 10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65 -XX:ActiveProcessorCount=2 -Xms64m -Xmx256m"
EXPOSE 8080 9090
ENTRYPOINT ["java", "-jar", "/app/service.jar"]
