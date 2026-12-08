# Built from the repository root: see compose.yaml
FROM maven:3-eclipse-temurin-25 AS build
WORKDIR /build
COPY . .
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -pl ledger-service -am package -DskipTests

FROM eclipse-temurin:25-jre
RUN useradd --system --no-create-home ledger
USER ledger
WORKDIR /app
COPY --from=build /build/ledger-service/target/ledger-service.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
