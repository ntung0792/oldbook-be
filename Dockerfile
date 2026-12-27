FROM eclipse-temurin:21-jdk AS build
WORKDIR /build
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 oldbook
WORKDIR /app
COPY --from=build /build/target/oldbook-be.jar app.jar
USER oldbook
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
