# Old Book: server

The API of a small used-book store. Built with Java 21, Spring Boot and PostgreSQL.
The website is in [oldbook-fe](https://github.com/ntung0792/oldbook-fe).

## Run it locally

You need Java 21 and Docker. Check that `JAVA_HOME` points to Java 21.

```sh
docker compose up -d
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

On Windows PowerShell, use `.\mvnw.cmd` and put quotes around the `-D` option.

- Health check: <http://localhost:8080/api/health>
- API description: <http://localhost:8080/api/openapi>

If port 5432 is taken, set `DB_PORT` to another port for both commands.

## Tests

```sh
./mvnw verify
```

Docker must be running, because the tests use a real PostgreSQL.

## Settings

| Variable | Meaning |
|---|---|
| `STORE_MODE` | `demo` or `real`. Required. The first start saves it in the database, and it cannot be changed afterwards. |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | The database connection. Required. |

The `local` profile sets all of these for development, in demo mode.

## Where things are

Each business area has its own package under `com.oldbook`, for example `store`. The `common` package has the
shared error format and request log. Database changes are in `src/main/resources/db/migration`, named by date and time.

## Rules for this code

- Every error response has a fixed `code`, and `fields` when input is wrong. The website turns codes into messages.
- Logs never contain request bodies, cookies, network addresses, search terms or order codes.
- This repository is public. Never commit secrets, real personal details or production settings.
