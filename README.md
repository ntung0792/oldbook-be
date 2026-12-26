# Old Book Store: backend

API for a small second-hand bookshop with an AI book-finding chatbot.

Java 21, Spring Boot 4.2.1, PostgreSQL 18 with pgvector 1.0.0, Flyway.

## Run

Needs JDK 21 (`JAVA_HOME`) and Docker.

| Command | What it does |
|---|---|
| `./mvnw spring-boot:test-run` | Starts the API on http://localhost:8080 with a throw-away database |
| `./mvnw verify` | Builds and runs all tests against a real PostgreSQL |

## Run everything together

Clone `oldbook-be` and `oldbook-fe` side by side. In `oldbook-be/deploy`, copy `.env.example` to `.env`, fill it in, then:

```
docker compose up -d --build --wait
```

The site opens on https://localhost. The certificate is made locally, so the browser warns once. `docker compose down` stops it and keeps the data.

Check: http://localhost:8080/actuator/health

To use your own database, set `DB_URL`, `DB_USER` and `DB_PASSWORD` and run `./mvnw spring-boot:run`.

Database changes are Flyway scripts in `src/main/resources/db/migration`. Never edit a script that has already been released; add a new one.

## Categories

The list is fixed. To change it, add a script such as `V9__rename_category.sql`:

```sql
UPDATE category SET name = 'Tên mới', slug = 'ten-moi' WHERE slug = 'khac';
INSERT INTO category (name, slug, position) VALUES ('Nấu ăn', 'nau-an', 11);
```

Move books to another category before deleting one. `position` sets the order.

## Local account

`spring-boot:test-run` and the tests use `admin` / `mat-khau-thu`. It exists only there. The server account comes from `deploy/.env`.
