FROM eclipse-temurin:21-jdk AS build
WORKDIR /build
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src/main src/main
RUN --mount=type=cache,target=/root/.m2 ./mvnw -q -ntp -DskipTests package

FROM eclipse-temurin:21-jre
RUN useradd --system app && mkdir -p /data/photos && chown -R app /data
COPY --from=build /build/target/oldbook.jar /app.jar
USER app
ENV PHOTOS_DIR=/data/photos
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "/app.jar"]
