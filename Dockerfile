FROM eclipse-temurin:21-jdk AS build
WORKDIR /build
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 oldbook && install -d -o oldbook /photos
WORKDIR /app
COPY --from=build /build/target/oldbook-be.jar app.jar
USER oldbook
# Gives memory back to the system after a large photo, instead of keeping it.
ENV MALLOC_ARENA_MAX=2 MALLOC_MMAP_THRESHOLD_=131072
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
