# syntax=docker/dockerfile:1
FROM eclipse-temurin:25-jdk AS build
WORKDIR /app

COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src src
RUN ./mvnw -B -DskipTests package

FROM eclipse-temurin:25-jre
WORKDIR /app
RUN useradd --system --create-home appuser
COPY --from=build /app/target/*.jar app.jar
USER appuser

EXPOSE 8080
# small on purpose: hosting is paid by memory (measured 409 MB before, 299 MB with these)
ENV MALLOC_ARENA_MAX=2 \
    SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=5
ENTRYPOINT ["sh", "-c", "exec java -XX:+UseSerialGC -Xmx256m -Xss512k -XX:TieredStopAtLevel=1 -Dserver.port=${PORT:-8080} -jar /app/app.jar"]
