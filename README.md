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

To fill the empty store with sample books, run it once more with `--command=add-sample-data`. See
[Sample data](#sample-data).

On Windows PowerShell, use `.\mvnw.cmd` and put quotes around the `-D` option.

- Health check: <http://localhost:8080/api/health>
- API description: <http://localhost:8080/api/openapi>

If port 5432 is taken, set `DB_PORT` to another port for both commands.

## Install a complete store

The [deploy](deploy/README.md) folder runs the website, the server and the database together. Its guide covers
installing, updating and backups.

## Tests

```sh
./mvnw verify
```

Docker must be running, because the tests use a real PostgreSQL.

## Settings

| Variable | Meaning |
|---|---|
| `VISITOR_KEY` | A random secret of at least 32 characters. It keeps visitors' network addresses anonymous. Required. |
| `TOKEN_KEY` | Another random secret of at least 32 characters. It signs the access tokens, so whoever knows it can sign in as anybody. Changing it signs nobody out, because browsers then ask for a new token. Required. |
| `GOOGLE_CLIENT_ID` | Lets customers sign in with Google. It is not a secret. Without it, Google sign-in is off. See the [deploy guide](deploy/README.md#sign-in-with-google). |
| `OPENAI_API_KEY`, `ANTHROPIC_API_KEY` | Let an AI assistant answer visitors' questions. They are secrets. A service without a key is skipped. Without any service, the assistant is off. See the [deploy guide](deploy/README.md#ai-assistant). |
| `OPENAI_MODEL`, `ANTHROPIC_MODEL` | The AI models. The defaults are `gpt-6-luna` and `claude-haiku-5-5`. |
| `OLLAMA_URL` | Where [Ollama](https://ollama.com) runs a model on your own computer, for example `http://localhost:11434`. Without it, Ollama is skipped. |
| `OLLAMA_MODEL`, `OLLAMA_CONTEXT` | Its model, and how many tokens that can read and write for one question. The defaults are `qwen2.5:3b`, whose licence does not cover commercial use, and `8192`. |
| `CHAT_PROVIDERS` | The order in which the services are asked. The default is `openai,anthropic,ollama`. |
| `OPENAI_TIMEOUT`, `ANTHROPIC_TIMEOUT`, `OLLAMA_TIMEOUT`, `CHAT_TIMEOUT` | The longest time for each service, and for all together. The defaults are `8s`, `8s`, `20s` and `25s`. |
| `CHAT_CONTEXT_TOKENS` | The space for the question, the conversation, and the books and policies that the search found. The default is 6,000 estimated tokens, and the smallest value 5,900. |
| `PHOTO_DIR` | The folder for uploaded photos, and for the music of the radio in its folder `music`. The web server shows it under `/photos`. Required. |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | The database connection. Required. |

The `local` profile sets all of these for development. It keeps photos in `local-photos` and shows them
itself.

Photos need the most memory. With a heap of 512 MB (`-Xmx512m`) and a limit of 1,200 MB for the whole program, the
largest allowed photos were processed without problems.

## Forgotten owner password

Run the `set-owner` command again, with the same or a new username. It replaces the password and signs out the
owner everywhere. To run it without a terminal, put the password in the `OWNER_PASSWORD` environment variable.

## Sample data

This command fills a new store for development and tests:

```sh
java -jar target/oldbook-be.jar --spring.profiles.active=local --command=add-sample-data
```

It refuses to run once the store has books, categories, customers, orders or settings, so it can never mix with real data.
No command deletes the data of a store. To start again with an empty database, remove your local one with
`docker compose down --volumes`.

The sample books are in `src/main/resources/sample`. Their covers were drawn for this project, and the contact details
are made up.

## Where things are

Each business area has its own package under `com.oldbook`: `store`, `owner`, `customer`, `catalog`, `photo`, `music`
and `order`. The `signin` package has the tokens, their cookies and the rules for who may use which address. The `sample`
package has the sample data for development. The `common` package has the shared error format, request log, passwords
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

## How the AI assistant works

- `POST /api/chat` answers one question through [Spring AI](https://docs.spring.io/spring-ai/reference/). `AiService`
  asks OpenAI, Anthropic and Ollama one after the other until one answers, each at most once. Only `AiProviders` knows
  what is different between them.
- The AI reads its rules (`src/main/resources/chat/instructions.txt`), the public details of the store, the
  conversation, and what `KnowledgeSearch` found for the question: at most 12 books and the policies. It never reads the
  whole catalogue. `ChatContext` fills a limited space, and what matters most comes first.
- The AI returns a text, the ids of the books it recommends, and the numbers of the books (`S1`) and policy parts (`C1`)
  that it used. Unknown ones are dropped, and the cards come from the database.
- The log says for each question how the search worked, what it found, what the AI used, and how many tokens it took. It
  never contains a question or an answer.
- Nothing is saved. The website sends the last questions and answers with each new question.
- The tests use a fake AI on the same computer (`FakeAi`), so they need no key and cost nothing.

## How Google sign-in works

- The website shows Google's own button. It gives the website a signed **ID token**, and the website sends that to
  `POST /api/customer/google/session`. The server then starts a normal login, as after a password.
- The server checks the signature with Google's public keys, and that the token is new and was made for this store and
  this browser. For the last part, Google repeats a value (`nonce`) that belongs to a cookie of the browser.
- Only Google's permanent number of a person finds an account. Google's email address is shown and used by the owner's
  search. Accounts with the same address are never connected by themselves.
- A customer can link a Google account with the current password, and unlink it again. An account that was created with
  Google has no phone number and no password, until the customer adds both and confirms that with Google
  (`POST /api/customer/password`). Then both ways open the same account.
- With a password, an account opens with its phone number, email address or nickname. Each belongs to one account. Nobody
  checks that the phone number belongs to the customer. When Google is linked, its address is used if the account has
  none and no other account has it.
- The owner cannot sign in with Google. While a temporary password is active, Google does not open the account either.
- The tests use a Google of their own, see `FakeGoogle`. To try the real one, follow the deploy guide and start the
  server with `GOOGLE_CLIENT_ID` set.

## How an email address is verified

- A new address, at registration or in the account, waits in `email_verification`. It opens nothing, and a verified
  address stays in use until the new one is verified. `EmailVerifications` sends the link in the background.
- The link is `STORE_URL/xac-nhan-email#…`, with a secret like the one for a new password, see below. It works once, for
  24 hours, and only while the customer is signed in to that account. So whoever gets the email because of a mistyped
  address can do nothing with it.
- `customer.verified_email` is the last verified address. The address of the account counts as verified while both are the
  same. Addresses from before this check still open the account, but are not verified.
- Google's address counts as verified, because the server checked Google's token and its `email_verified` claim. Signing
  in with Google also verifies the same address in the account.
- An address that another account uses cannot be verified. The answer does not say so. Only the email does.
- Each account and each address gets at most 5 of these emails an hour.

## How a forgotten password is reset

- `POST /api/customer/password-reset` takes a phone number, email address or nickname. The answer is always the same.
  `PasswordResets` sends the link in the background to the verified address of the account, or else to Google's address.
  An address that is not verified never gets a link.
- The link is `STORE_URL/dat-lai-mat-khau#…`. The part after `#` is a random secret that browsers do not send to the
  server. The database keeps only its hash. It works once, for 30 minutes, until the next request, or until the password,
  the email address or the nickname changes.
- An account without a password gets an email that says to use Google. A disabled account and one with a temporary
  password get none.

## How emails about orders work

- Placing an order or changing its status saves a row in `order_email` in the same transaction. A task sends the waiting
  rows every 5 seconds (`OrderEmailSender`), so nobody waits for the mail service and a restart loses nothing.
- The row has no address and no text. Both come from the order when the email is sent, so a corrected address counts.
- When the page did not ask for an address, the order gets one from the account: the verified address, one that is not
  verified yet, or the one of the linked Google account. An empty address means that the customer
  wants no emails.
- After a failure it tries again with growing pauses, for up to 24 hours.
- An empty `MAIL_HOST` turns emails off. This is the default, also for development.
- The tests send to a mailbox in a container (Mailpit). No test sends a real email.

## Rules for this code

- Every error response has a fixed `code`, and `fields` when input is wrong. The website turns codes into messages.
- Every address under `/api/admin` needs the role `OWNER`, except signing in and refreshing.
- Everything under `/api/customer` needs the role `CUSTOMER`, except registration, `/api/customer/session` and
  signing in with Google.
- Every change needs the `XSRF-TOKEN` cookie repeated in the `X-XSRF-TOKEN` header.
- Logs never contain request bodies, cookies, network addresses, search terms, order codes or email addresses.
- This repository is public. Never commit secrets, real personal details or production settings.
