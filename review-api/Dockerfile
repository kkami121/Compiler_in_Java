# syntax=docker/dockerfile:1
FROM maven:3.10.2-eclipse-temurin-27 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q install
COPY review-api/pom.xml review-api/pom.xml
COPY review-api/src/main review-api/src/main
RUN --mount=type=cache,target=/root/.m2 mvn -B -q -f review-api/pom.xml -Dmaven.test.skip=true package

FROM eclipse-temurin:17-jre-noble
WORKDIR /app
COPY --from=build /build/review-api/target/review-api.jar /app/review-api.jar
USER 10001:10001
EXPOSE 8081
ENTRYPOINT ["java","-Xmx512m","-XX:-CreateCoredumpOnCrash","-XX:-HeapDumpOnOutOfMemoryError","-jar","/app/review-api.jar"]
