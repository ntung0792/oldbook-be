# Old Book Store: backend

API for a small second-hand bookshop with an AI book-finding chatbot.

Java 21, Spring Boot 4.2.1, PostgreSQL 18 with pgvector 1.0.0, Flyway.

## Run

Needs JDK 21 (`JAVA_HOME`) and Docker.

| Command | What it does |
|---|---|
| `./mvnw spring-boot:test-run` | Starts the API on http://localhost:8080 with a throw-away database |
| `./mvnw verify` | Builds and runs all tests against a real PostgreSQL |

Check: http://localhost:8080/actuator/health

To use your own database, set `DB_URL`, `DB_USER` and `DB_PASSWORD` and run `./mvnw spring-boot:run`.

Database changes are Flyway scripts in `src/main/resources/db/migration`. Never edit a script that has already been released; add a new one.
