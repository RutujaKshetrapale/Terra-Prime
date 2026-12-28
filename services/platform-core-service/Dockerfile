FROM maven:3.9.9-eclipse-temurin-21-alpine AS build
WORKDIR /workspace
COPY pom.xml .
COPY libs/java-common ./libs/java-common
COPY services/api-gateway/pom.xml ./services/api-gateway/pom.xml
COPY services/platform-core-service ./services/platform-core-service
COPY services/api-registry-service/pom.xml ./services/api-registry-service/pom.xml
COPY services/code-intelligence-service/pom.xml ./services/code-intelligence-service/pom.xml
COPY services/dependency-graph-service/pom.xml ./services/dependency-graph-service/pom.xml
COPY services/release-governance-service/pom.xml ./services/release-governance-service/pom.xml
RUN mvn -B -pl services/platform-core-service -am package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S terraprime && adduser -S terraprime -G terraprime
WORKDIR /app
COPY --from=build /workspace/services/platform-core-service/target/*.jar app.jar
USER terraprime
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
