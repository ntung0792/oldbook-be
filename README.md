# Old Book: server

The API of a small used-book store. Built with Java 21, Spring Boot and PostgreSQL.
The website is in [oldbook-fe](https://github.com/ntung0792/oldbook-fe).

## Run it locally

You need Java 21 and Docker. Check that `JAVA_HOME` points to Java 21.

```sh
docker compose up -d
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Create the owner account once. It asks for a password of at least 12 characters:

```sh
./mvnw -q package -DskipTests
java -jar target/oldbook-be.jar --spring.profiles.active=local --command=set-owner --username=owner
```

To fill the store with sample books, use `--command=reset-demo` instead. See [Sample data](#sample-data-for-the-demo).

On Windows PowerShell, use `.\mvnw.cmd` and put quotes around the `-D` option.

- Health check: <http://localhost:8080/api/health>
- API description: <http://localhost:8080/api/openapi>

If port 5432 is taken, set `DB_PORT` to another port for both commands.

## Install a complete store

The [deploy](deploy/README.md) folder runs the website, the server and the database together. Its guide covers
installing, updating, backups and the weekly demo reset.

## Tests

```sh
./mvnw verify
```

Docker must be running, because the tests use a real PostgreSQL.

## Settings

| Variable | Meaning |
|---|---|
| `STORE_MODE` | `demo` or `real`. Required. The first start saves it in the database, and it cannot be changed afterwards. |
| `VISITOR_KEY` | A random secret of at least 32 characters. It keeps visitors' network addresses anonymous. Required. |
| `PHOTO_DIR` | The folder for uploaded photos. The web server shows it under `/photos`. Required. |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | The database connection. Required. |

The `local` profile sets all of these for development, in demo mode. It keeps photos in `local-photos` and shows them
itself.

Photos need the most memory. With a heap of 512 MB (`-Xmx512m`) and a limit of 1,000 MB for the whole program, the
largest allowed photos were processed without problems.

## Forgotten owner password

Run the `set-owner` command again, with the same or a new username. It replaces the password and signs out the
owner everywhere. To run it without a terminal, put the password in the `OWNER_PASSWORD` environment variable.

## Sample data for the demo

This command puts a demo store back to its first state, and also fills a new one:

```sh
java -jar target/oldbook-be.jar --spring.profiles.active=local --command=reset-demo --username=owner
```

**It deletes all orders, books, uploads and settings**, adds the sample data, sets the owner's username and password,
and signs out every session. The password is given as for `set-owner`. The server can keep running. The command
refuses to work on a real store.

The sample books are in `src/main/resources/demo`. Their covers were drawn for this project, and the contact details
are made up.

## Where things are

Each business area has its own package under `com.oldbook`: `store`, `owner`, `customer`, `catalog`, `photo` and
`order`. The `demo` package has the sample data and the reset. The `common` package has the shared error format,
request log, sessions, passwords and attempt limits.
The rules for changing an order are in `order/Order.java`. Database changes are in `src/main/resources/db/migration`,
named by date and time.

## Rules for this code

- Every error response has a fixed `code`, and `fields` when input is wrong. The website turns codes into messages.
- Every address under `/api/admin` needs a session with the role `OWNER`. The owner and customers have separate
  cookies, `owner-session` and `customer-session`. The address decides which one counts.
- Everything under `/api/customer` needs a session with the role `CUSTOMER`, except registration and
  `/api/customer/session`.
- Every change needs the `XSRF-TOKEN` cookie repeated in the `X-XSRF-TOKEN` header.
- Logs never contain request bodies, cookies, network addresses, search terms or order codes.
- This repository is public. Never commit secrets, real personal details or production settings.
