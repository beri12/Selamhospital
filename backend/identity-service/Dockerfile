FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml /src/pom.xml
COPY common /src/common
COPY identity-service /src/identity-service
RUN mvn -q -pl common,identity-service -am clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S selam && adduser -S selam -G selam
WORKDIR /app
COPY --from=build /src/identity-service/target/identity-service-*.jar /app/app.jar
USER selam
EXPOSE 8081
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -Duser.timezone=Africa/Addis_Ababa"
HEALTHCHECK --interval=30s --timeout=3s CMD wget -qO- http://localhost:8081/actuator/health/liveness || exit 1
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
