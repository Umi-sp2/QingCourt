FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY src ./src
RUN mvn -ntp -B package -DskipTests
FROM eclipse-temurin:21-jre
WORKDIR /srv
COPY --from=build /workspace/target/campus-1.0.0.jar app.jar
USER 10001
ENTRYPOINT ["java","-Xmx512m","-jar","app.jar"]

