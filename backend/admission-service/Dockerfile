FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml /src/pom.xml
COPY common /src/common
COPY admission-service /src/admission-service
RUN mvn -q -pl common,admission-service -am clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S selam && adduser -S selam -G selam
WORKDIR /app
COPY --from=build /src/admission-service/target/admission-service-*.jar /app/app.jar
USER selam
EXPOSE 8088
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -Duser.timezone=Africa/Addis_Ababa"
HEALTHCHECK --interval=30s --timeout=3s CMD wget -qO- http://localhost:8088/actuator/health/liveness || exit 1
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app/app.jar"]
