FROM maven:3.9.9-eclipse-temurin-21-alpine AS build
WORKDIR /workspace
COPY pom.xml .
COPY libs/java-common ./libs/java-common
COPY services/api-gateway/pom.xml ./services/api-gateway/pom.xml
COPY services/platform-core-service/pom.xml ./services/platform-core-service/pom.xml
COPY services/api-registry-service/pom.xml ./services/api-registry-service/pom.xml
COPY services/code-intelligence-service/pom.xml ./services/code-intelligence-service/pom.xml
COPY services/dependency-graph-service/pom.xml ./services/dependency-graph-service/pom.xml
COPY services/release-governance-service ./services/release-governance-service
RUN mvn -B -pl services/release-governance-service -am package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S terraprime && adduser -S terraprime -G terraprime
WORKDIR /app
COPY --from=build /workspace/services/release-governance-service/target/*.jar app.jar
USER terraprime
EXPOSE 8086
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
