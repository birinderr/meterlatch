# Combined API and worker for a single free host. Local development still uses Compose and Maven.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY backend/mvnw backend/pom.xml ./backend/
COPY backend/.mvn ./backend/.mvn
COPY backend/src ./backend/src
RUN chmod +x backend/mvnw && backend/mvnw -B -f backend/pom.xml -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/backend/target/meterlatch-backend-0.1.0-SNAPSHOT.jar /app/meterlatch.jar
ENV SPRING_PROFILES_ACTIVE=demo
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70.0", "-jar", "/app/meterlatch.jar"]
