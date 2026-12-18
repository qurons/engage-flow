# Builds one app image: --build-arg APP=api|worker
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY . .
ARG APP=api
RUN mvn -q -B -pl apps/${APP} -am -DskipTests package \
    && cp apps/${APP}/target/${APP}-*.jar /app.jar

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 engageflow
USER 10001
COPY --from=build /app.jar /app/app.jar
EXPOSE 8080 8081
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
