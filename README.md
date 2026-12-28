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
| `TOKEN_KEY` | Another random secret of at least 32 characters. It signs the access tokens, so whoever knows it can sign in as anybody. Changing it signs nobody out, because browsers then ask for a new token. Required. |
| `GOOGLE_CLIENT_ID` | Lets customers sign in with Google. It is not a secret. Without it, Google sign-in is off. See the [deploy guide](deploy/README.md#sign-in-with-google). |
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
and signs everybody out. The password is given as for `set-owner`. The server can keep running. The command
refuses to work on a real store.

The sample books are in `src/main/resources/demo`. Their covers were drawn for this project, and the contact details
are made up.

## Where things are

Each business area has its own package under `com.oldbook`: `store`, `owner`, `customer`, `catalog`, `photo` and
`order`. The `signin` package has the tokens, their cookies and the rules for who may use which address. The `demo`
package has the sample data and the reset. The `common` package has the shared error format, request log, passwords
and attempt limits. The rules for changing an order are in `order/Order.java`. Database changes are in
`src/main/resources/db/migration`, named by date and time.

## How signing in works

- After the password check, the browser gets two cookies that scripts cannot read. The **access token** is a signed JWT
  with the person and role. It lasts 10 minutes and is checked without the database. The **refresh token** is a random
  value. The database has only its hash.
- When the access token has expired, the website calls `POST /api/customer/session/refresh`, or the same under
  `/api/admin`. The answer replaces both tokens.
- A refresh token works once. If an old one is used again after 30 seconds, someone may have stolen it, so that login
  ends. Within 30 seconds it is probably a second tab, which gets an access token only.
- A login ends after 30 days for customers and 7 days for the owner, and earlier by signing out, a new password, a
  temporary password, or disabling or deleting the account. The server remembers ended logins for a few minutes, so
  their access tokens stop working too. After a command such as `set-owner` this takes up to a minute.
- The owner and customers have separate cookies, such as `owner-access` and `customer-access`. The address decides
  which ones count. A bad or old token never causes an error. It only means that the visitor is a guest.

## How Google sign-in works

- The website shows Google's own button. It gives the website a signed **ID token**, and the website sends that to
  `POST /api/customer/google/session`. The server then starts a normal login, as after a password.
- The server checks the signature with Google's public keys, and that the token is new and was made for this store and
  this browser. For the last part, Google repeats a value (`nonce`) that belongs to a cookie of the browser.
- Only Google's permanent number of a person finds an account. The email address is only shown, and used by the owner's
  search. Accounts with the same address are never connected by themselves.
- A customer can link a Google account with the current password, and unlink it again. An account that was created with
  Google has no phone number and no password.
- The owner cannot sign in with Google. While a temporary password is active, Google does not open the account either.
- The tests use a Google of their own, see `FakeGoogle`. To try the real one, follow the deploy guide and start the
  server with `GOOGLE_CLIENT_ID` set.

## Rules for this code

- Every error response has a fixed `code`, and `fields` when input is wrong. The website turns codes into messages.
- Every address under `/api/admin` needs the role `OWNER`, except signing in and refreshing.
- Everything under `/api/customer` needs the role `CUSTOMER`, except registration, `/api/customer/session` and
  signing in with Google.
- Every change needs the `XSRF-TOKEN` cookie repeated in the `X-XSRF-TOKEN` header.
- Logs never contain request bodies, cookies, network addresses, search terms or order codes.
- This repository is public. Never commit secrets, real personal details or production settings.
