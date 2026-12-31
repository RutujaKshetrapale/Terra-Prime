FROM maven:3.9.9-eclipse-temurin-21-alpine AS build
WORKDIR /workspace
COPY pom.xml .
COPY libs/java-common ./libs/java-common
COPY services/api-gateway/pom.xml ./services/api-gateway/pom.xml
COPY services/platform-core-service/pom.xml ./services/platform-core-service/pom.xml
COPY services/api-registry-service/pom.xml ./services/api-registry-service/pom.xml
COPY services/code-intelligence-service ./services/code-intelligence-service
COPY services/dependency-graph-service/pom.xml ./services/dependency-graph-service/pom.xml
COPY services/release-governance-service/pom.xml ./services/release-governance-service/pom.xml
RUN mvn -B -pl services/code-intelligence-service -am package -DskipTests

FROM eclipse-temurin:21-jre
RUN groupadd --system terraprime && useradd --system --gid terraprime terraprime
WORKDIR /app
COPY --from=build /workspace/services/code-intelligence-service/target/*.jar app.jar
USER terraprime
EXPOSE 8083
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
