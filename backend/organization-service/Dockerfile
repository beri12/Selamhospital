# Build
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
# The whole backend: the root pom names every module, and Maven refuses to
# build when a module it names is missing. .dockerignore leaves out build output.
COPY . /src
RUN mvn -q -pl common,organization-service -am clean package -DskipTests

# Run
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S selam && adduser -S selam -G selam
WORKDIR /app
COPY --from=build /src/organization-service/target/organization-service-*.jar /app/app.jar
USER selam
EXPOSE 8094
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -Duser.timezone=Africa/Addis_Ababa"
HEALTHCHECK --interval=30s --timeout=3s CMD wget -qO- http://localhost:8094/actuator/health/liveness || exit 1
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
