# Installing and running a store

This folder runs a complete store with Docker Compose: the website, the server and the database. You need Docker with
Compose, and a terminal. The same version runs on your own computer and on a server. Only the settings in `.env` and
the data differ. Run every command in the folder of the installation, unless a step says otherwise.

- [Build the images](#build-the-images)
- [Install](#install)
- [Sample data on your own computer](#sample-data-on-your-own-computer)
- [Update and roll back](#update-and-roll-back)
- [Sign-in with Google](#sign-in-with-google)
- [AI assistant](#ai-assistant)
- [Reset the owner password](#reset-the-owner-password)
- [Help a customer who forgot the password](#help-a-customer-who-forgot-the-password)
- [When a customer deletes the account](#when-a-customer-deletes-the-account)
- [Back up and restore](#back-up-and-restore)
- [Check the store](#check-the-store)
- [Protect the server](#protect-the-server)
- [Alerts and regular checks](#alerts-and-regular-checks)
- [Monitoring](#monitoring)
- [Memory](#memory)

## Build the images

Build on your own computer, because building needs more memory than a small server has. A version is the full commit ID
of the `main` branch of each repository. Replace the two examples:

```sh
SERVER=0123456789abcdef0123456789abcdef01234567
WEBSITE=89abcdef0123456789abcdef0123456789abcdef
docker build -t oldbook-be:$SERVER "https://github.com/ntung0792/oldbook-be.git#$SERVER"
docker build -t oldbook-fe:$WEBSITE "https://github.com/ntung0792/oldbook-fe.git#$WEBSITE"
```

For a store on another server, build the same images into two files, without keeping the images on your computer, and send
them there, about 320 MB:

```sh
pack() {
	docker build --provenance=false --platform linux/amd64 -t "oldbook-$1:$2" -o type=docker,dest=oldbook-$1.tar \
		"https://github.com/ntung0792/oldbook-$1.git#$2" && gzip -f oldbook-$1.tar
}
pack be $SERVER
pack fe $WEBSITE
scp oldbook-be.tar.gz oldbook-fe.tar.gz you@your-server:
```

Then, on the server:

```sh
sudo docker load -i oldbook-be.tar.gz
sudo docker load -i oldbook-fe.tar.gz
rm oldbook-be.tar.gz oldbook-fe.tar.gz
```

If a build fails because something is missing ("Cannot find module"), a download was probably incomplete.
Repeat it with `--no-cache-filter build` after `docker build`.

## Install

1. Make a new folder for the installation, for example `/opt/oldbook`. Copy all files of this folder into it,
   including the hidden file `.env.example`.
2. Create the settings file, which only you can read:

   ```sh
   cp .env.example .env
   chmod 600 .env
   ```

3. Fill in `.env`. The file explains every setting. Use new random values for every installation, never
   those of another one. For a public address, read [On a server with a domain](#on-a-server-with-a-domain)
   first.
4. Start the store. This takes up to a minute or two:

   ```sh
   docker compose up -d --wait
   ```

5. Create the owner account. The command asks for a password of at least 12 characters:

   ```sh
   docker compose run --rm api --command=set-owner --username=owner
   ```

6. Open the address and sign in at `/quan-ly`. The store is empty. Fill in the settings and add your books. Customers
   can order as soon as a delivery fee is set.

### On a server with a domain

The server needs Docker with Compose, and has to be [protected](#protect-the-server).

**The installation belongs to root.** Do not add your user to the group `docker`: it gives full control of the server
without a password. So on the server, **put `sudo` before every `docker` command and every script of this guide**, and use
`sudo crontab -e`. Instead of steps 1 and 2 above, with the full commit ID of the server and the name of your user:

```sh
SERVER=0123456789abcdef0123456789abcdef01234567
sudo install -d -o root -g root -m 755 /opt/oldbook
curl -fsSL "https://github.com/ntung0792/oldbook-be/archive/$SERVER.tar.gz" | sudo tar -xz -C /opt/oldbook \
	--strip-components=2 --no-same-owner --no-same-permissions "oldbook-be-$SERVER/deploy"
cd /opt/oldbook
sudo install -o root -g root -m 600 .env.example .env
sudo install -d -o root -g you -m 2750 backups
```

| What | Owner and group | Rights | Your user without `sudo` |
|---|---|---|---|
| `/opt/oldbook` and the scripts | root, root | 755 | Can read, not change |
| `.env` with the secrets | root, root | 600 | Nothing |
| `backups` and the folders in it | root, your user | 2750 | Can read and copy, not change or delete |
| The files of a backup | root, your user | 640 | Can read and copy, not change or delete |

The 2 in 2750 gives every new backup the same group as the folder. Edit the settings with `sudo nano .env`.

Before you paste several commands at once, run `sudo -v` alone. Otherwise the question for the password can swallow the next
lines.

1. In the DNS, give the domain and `www` one A record each, with the address of the server. Remove every other A and AAAA
   record of both names, and switch off any proxy or CDN of the DNS provider. With a proxy, it could read the passwords of
   your customers, and the store could not tell visitors apart. Check both names, for example with
   `nslookup www.books.example.com`.
2. Open the ports of the website: `sudo ufw allow 80/tcp` and `sudo ufw allow 443/tcp`. Port 80 is needed for the
   certificate.
3. In `.env`, set these two without `https://`. The second one leads visitors to the first:

   ```
   SITE_ADDRESS=books.example.com
   REDIRECT_FROM=www.books.example.com
   ```

The web server gets the certificates at the first start and renews them by itself. They are kept in a volume, so an update
does not ask for new ones. If the browser shows a warning, read `docker compose logs web`. Correct the cause before you
try again, because only a few attempts an hour are allowed.

As long as the delivery fee in the settings is empty, visitors can look at the store but not order. Emails, sign-in with
Google, the assistant and the monitoring are off until you fill in their settings.

### Sample data on your own computer

To develop or test with a filled store, run this after step 5:

```sh
docker compose run --rm api --command=add-sample-data
```

It adds sample books, made-up contact details and a made-up bank account. It works only in a new store without books,
categories, customers, orders and settings. Otherwise it changes nothing. **Do not run it on the server of your real
store.**

To start again from the beginning, `docker compose down --volumes` removes this installation **with all its books,
orders, accounts and photos**. Only a backup brings them back. The store itself has no command that deletes its data.

### Two stores on one computer

Repeat all steps in a second folder. Give it another `COMPOSE_PROJECT_NAME`, other random values and other ports, for
example:

```sh
SITE_ADDRESS=http://localhost
HTTP_PORT=127.0.0.1:8081
HTTPS_PORT=127.0.0.1:8444
```

This store opens at <http://localhost:8081>. The two stores share nothing: each has its own database, photos, owner
account, secrets and settings. Browsers do keep one owner sign-in and one customer sign-in for all ports of
`localhost`, so use a private window for the second store.

## Update and roll back

1. Build the new images and send them to the server, see [Build the images](#build-the-images).
2. Read the notes below. If `compose.yaml` or a script changed as well, copy the new files into the folder. Keep your
   `.env`, and keep the old `compose.yaml` under another name. On a server, the command with `curl` from
   [On a server with a domain](#on-a-server-with-a-domain) does this. It does not touch `.env` and `backups`.
3. Start the new versions. Name both, also if only one is new:

   ```sh
   ./update.sh $SERVER $WEBSITE
   ```

   This makes a backup, starts the new versions and opens the store. Database changes run by themselves. The store is away
   for up to a minute. If something does not work, the old versions are started again, which can take a few minutes.
4. Open the store and try it.
5. Keep the images of the version before, for a rollback. Remove older ones by name: `docker images "oldbook-*"` shows
   them, `docker image rm oldbook-be:OLDER_VERSION` removes one. Docker refuses to remove an image that is in use.

**Roll back:** run `./update.sh` with the old versions. Every update shows this command. The older server also works with
the newer database, unless the notes of an update say otherwise. In that case, restore the backup from before the update.
Orders that came in after it are then missing.

If the connection breaks during an update, connect again and run `docker compose up -d --wait`. This starts the versions
that worked before. Then try the update again.

**The update that adds customer accounts** keeps all existing orders as they are. They stay guest orders: customers
find them with the order code and phone number as before, and they never appear in an account. The owner has to sign in
again once. If you roll back this update, accounts are unavailable until you update again, but nothing in them is lost.
Orders placed in the meantime are guest orders.

**The update to sign-in with tokens** needs a new setting. Copy the new `compose.yaml` and `backup.sh` into the folder,
and add `TOKEN_KEY` to `.env` with a new value from `openssl rand -hex 32`. Everybody, including the owner, signs in
again once. Accounts, passwords and orders do not change. Update the website and the server together. After a rollback,
everybody signs in again once more.

**The update that removes the demo mode** keeps all data. A store that was installed as a demo becomes an ordinary store:
new order codes no longer start with `DEMO-`, and existing codes keep working. Copy the new `compose.yaml` into the
folder, and delete `STORE_MODE`, `DEMO_OWNER_USERNAME` and `DEMO_OWNER_PASSWORD` from `.env`. A former demo has no bank
account of its own, so customers can pay by transfer only after the owner enters one in the settings. For a rollback,
put the old `compose.yaml` and `STORE_MODE` back: the old value, or `real` for a store that was first installed with the
new version.

**The update that adds order emails and the shipping code** keeps all data. Update the website and the server together,
because the old website cannot ship orders any more. Copy the new `compose.yaml` into the folder. Emails stay off until
you add their settings, see [Emails about orders](#emails-about-orders). After a rollback, the older server sends no
emails. Emails that wait at that moment are sent if you update again within 24 hours.

**The update that adds the email about completed orders** keeps all data. An older server that already sends emails does
not know this one, and cannot open orders that have it. So right after a rollback to such a server, delete the records
of these emails. The orders themselves do not change:

```sh
docker compose exec -T db psql -U oldbook -c "DELETE FROM order_email WHERE kind = 'COMPLETED'"
```

**The update that adds verified email addresses** keeps all data. Existing addresses still open their accounts, but links
for a new password go only to verified ones. Customers verify their address in the account page, or by signing in with
the Google account that has the same address. After a rollback, the older server sends links to addresses that are not
verified again.

**The update to Spring AI** changes no data. The setting `CHAT_MODEL` is now called `OPENAI_MODEL`. Copy the new
`compose.yaml` into the folder, and rename the setting in `.env` if it is there. Without it, the model is `gpt-6-luna`.
The server may now use 1,200 MB of memory instead of 1,000. For a rollback, put the old `compose.yaml` and the old name
back.

**The update with Anthropic as a second AI service** changes no data. Copy the new `compose.yaml` into the folder. Without
`ANTHROPIC_API_KEY` in `.env`, only OpenAI answers, now within 8 seconds instead of 25. For a rollback, put the old
`compose.yaml` back.

**The update with Ollama as a third AI service** changes no data. Copy the new `compose.yaml` into the folder. Without
`OLLAMA_URL`, nothing changes. See [A model on your own computer](#a-model-on-your-own-computer).

**The update with pgvector** prepares the search by meaning for the assistant. It adds one empty table and changes no other data.
Copy the new `compose.yaml` into the folder: the database now comes from another image, with the same PostgreSQL and the same
data. For a rollback, put only the old `SERVER_VERSION` back and **keep the new `compose.yaml`**. With the old database image,
the store would open, but `backup.sh` would fail.

**The update with the search by meaning** changes no data of the shop. Copy the new `compose.yaml` into the folder. Without
`EMBEDDING_PROVIDER`, no text is sent anywhere. See [Search by meaning](#search-by-meaning).

**The update that lets the owner delete books** changes no data. After a rollback, the older server cannot cancel an order
that contains a deleted book. Everything else about such an order works.

**The update with the monitoring** changes no data, and the monitoring is off until you set it up. Copy the new
`compose.yaml`, `backup.sh`, `check-monitoring.sh` and the folder `monitoring` into the folder of the installation, and update the website and the server
together. See [Monitoring](#monitoring). For a rollback, switch the monitoring off first, then put the old versions and
the old `compose.yaml` back.

**The update with the second address** changes no data. Copy the new `compose.yaml`, `update.sh` and `copy-backup.sh` into
the folder. Without `REDIRECT_FROM` in `.env`, nothing changes.

## Emails about orders

This is optional. With it, customers who enter an email address hear when their order is placed, confirmed, shipped,
completed or cancelled, and you hear about every new order. Without it, the checkout does not ask for an address.

**With Gmail**, for up to about 500 emails a day:

1. Turn on 2-step verification for the Google account: <https://myaccount.google.com/security>
2. Create an app password at <https://myaccount.google.com/apppasswords>. It opens only this account's mail and can be
   deleted there at any time. Never use your normal password.
3. Fill in `.env`:

   ```
   MAIL_HOST=smtp.gmail.com
   MAIL_PORT=587
   MAIL_USERNAME=the Gmail address
   MAIL_PASSWORD=the app password, without spaces
   MAIL_FROM=the same Gmail address
   MAIL_OWNER=where you want to hear about new orders
   STORE_URL=the address of the store, for example https://books.example.com
   ```

4. Run `docker compose up -d --wait`, place an order with your own email address, and look at the order in the owner area.

**Some server providers block the ports for email**, 25, 465 and 587. Then use a mail provider that accepts port 2525, with the
domain of the store, and add the DNS records that the provider asks for. Without them, emails land in the spam folder.

If an email cannot be sent, the store tries again for 24 hours. The order page shows this. To see the reason, run
`docker compose logs api | grep "was not sent"`. `MailAuthenticationException` means that the username or app password is
wrong. A wrong address or `STORE_URL` stops the server at the start with a message that names the setting.

## Sign-in with Google

This is optional and free. Without it, the store shows no Google button and everything else works. Google knows the
store only by a **client ID**. It is public, so it can be read in the website. There is no secret to keep.

1. Open <https://console.cloud.google.com> with your Google account and create a project. If Google offers a free
   trial or asks for a payment method, you can skip it. This feature needs neither.
2. Open **Google Auth Platform** and answer the questions under **Branding**: the name of the store, your email address
   for support, and **External** as the audience.
3. Open **Clients**, then **Create client**, and choose **Web application**.
4. Under **Authorized JavaScript origins**, add every address of the website, without a path:

   | Where | Origins to add |
   |---|---|
   | On your own computer | `http://localhost`, and the same with each port you use, such as `http://localhost:5173` and `http://localhost:8081` |
   | On the internet | `https://` and your domain, such as `https://books.example.com` |

   Leave **Authorized redirect URIs** empty. Better use one client for your own computer and another for the public
   store.
5. Copy the client ID, which ends in `.apps.googleusercontent.com`, into `GOOGLE_CLIENT_ID` in `.env`. Google also
   offers a client secret. Do not copy it, because the store does not use it.
6. Run `docker compose up -d --wait`. The button appears on the sign-in page. A new origin can take some time to work.
7. Before other people use it, open **Audience** and publish the app. The store asks only for the name and email
   address, so Google has nothing to review.

To turn it off, empty the setting and run the command from step 6 again. Customers who signed up with Google cannot
sign in until it is back. Their accounts and orders stay.

## AI assistant

This is optional. With it, visitors can ask questions about books and the store on the website. The answers come from
OpenAI or Anthropic, which cost money for every question. One of them is enough. With both, the second one answers when the
first one fails. A [model on your own computer](#a-model-on-your-own-computer) can be the last one. Without any, the
website shows no chat.

1. In your account at OpenAI, make a project only for the store, and at Anthropic a workspace. Give each a hard spending
   limit, for example 10 USD a month, and leave automatic recharging off. An alert alone does not stop the spending.
2. Create a key in this project or workspace. It is a secret: whoever knows it can spend your credit.
3. Fill in `.env`. Leave the key of a service empty that you do not use:

   ```
   OPENAI_API_KEY=the key
   ANTHROPIC_API_KEY=the key
   CHAT_PROVIDERS=openai,anthropic,ollama
   ```

   `CHAT_PROVIDERS` is the order. To use only one service, name only that one.
4. Run `docker compose up -d --wait` and ask a question on the website.

The server answers at most 200 questions in 24 hours, and 20 an hour from one visitor. It sends the service the question, the
last four questions and answers, at most 12 books that the search found and those mentioned before, the policies and the
public details of the store. Phone numbers and email addresses
in questions are hidden first. Orders, accounts and bank details are never sent, and the server saves no conversations.

A service gets 8 seconds for its answer, Ollama 20, and all together 25. Each is asked only once for a question. A question that
one service refuses is not given to the next. When none answers, the chat shows the phone number of the store.

When the assistant does not answer, the shop works as usual. The reason is in the log, without the question:

```sh
docker compose logs api | grep Chat:
```

The log names the service. `status 401` means a wrong key. The money is used up when OpenAI says `credit_balance_exhausted`
or `spend_limit_exceeded`, or Anthropic `billing_error`. Look at the credit in your account as well when Anthropic says
`status 400 invalid_request_error`. To turn the assistant off, leave both keys and `OLLAMA_URL` empty and run
`docker compose up -d --wait`.

### A model on your own computer

This is optional too. [Ollama](https://ollama.com) runs an AI model on the computer of the store, without a key and without
costs for each question. It is weaker than the services above and much slower without a graphics card, so ask it last.

**Check the licence first.** The preset `qwen2.5:3b` is only for development and tests: its licence does not cover commercial
use. For a store, choose a model whose licence allows it, and check exactly that model and version.

**Switch on**

1. Fill in `.env`:

   ```
   COMPOSE_PROFILES=ollama
   OLLAMA_URL=http://ollama:11434
   OLLAMA_MODEL=the model
   ```

   `OLLAMA_MEMORY` and `OLLAMA_CPUS` limit what it may use. Leave at least one core for the store.
2. Start Ollama and download the model, a few GB. Then start the rest:

   ```sh
   docker compose up -d ollama
   docker compose exec ollama ollama pull the-model
   docker compose up -d --wait
   ```

3. Load the model, also after every restart of the computer. Otherwise the first visitor waits for it:

   ```sh
   docker compose exec ollama ollama run the-model "" > /dev/null
   ```

4. Ask questions on the website and look at the times in the log (`docker compose logs api | grep Chat:`). To test only Ollama,
   set `CHAT_PROVIDERS=ollama` for this time.

**Expect slow answers without a graphics card.** With `qwen2.5:3b`, 3 cores of a fast laptop and 34 books, the first answer
took 53 seconds, and the next one 8, because Ollama remembers the text that it has already read. Until it has read
everything once, visitors get the usual error after `OLLAMA_TIMEOUT`. It reads the books again when one of them changes. If
most answers are too slow on your server, switch Ollama off. It used 2.5 GB of memory.

**Change the model:** download the new one as in step 2, change `OLLAMA_MODEL`, and run `docker compose up -d --wait`. Delete
the old one with `docker compose exec ollama ollama rm the-old-model`.

**Switch off:** `docker compose stop ollama`, then empty `COMPOSE_PROFILES` and `OLLAMA_URL`, and run
`docker compose up -d --wait`.

**An Ollama that is already installed on the computer** can be used instead, so there is only one. Leave `COMPOSE_PROFILES`
empty and set `OLLAMA_URL=http://host.docker.internal:11434`. On Linux, Ollama must also listen for Docker, which its setting
`OLLAMA_HOST` does. It has no password, so the firewall must close port 11434 to the internet. The limits in `.env` do not
apply to it: set them in its system service, with `CPUQuota=300%` and `MemoryMax=4G`, for example.

The log says why Ollama gave no answer: `status 404` means that the model is not downloaded, `status 503` that it is busy,
and `ResourceAccessException` or `ConnectException` that it does not run. With `not asked`, the text was too long for
`OLLAMA_CONTEXT`. A higher value needs more memory.

### Search by meaning

The assistant reads only the books that its search finds for a question. With this setting it also searches by meaning and
finds "Vũ trụ" for a question about astronomy. Without it, only words are compared, and vague questions such as "Sách hay"
find nothing. So switch it on when you use the assistant. The server
turns the text of each book and each topic of the policies into a vector, a list of numbers that stands for its meaning.
Prices, stock and data of customers are never in these texts.

**Switch on:** set one of these in `.env` and run `docker compose up -d --wait`.

| `EMBEDDING_PROVIDER` | Model | Needs |
|---|---|---|
| `openai` | `text-embedding-3-large` | `OPENAI_API_KEY`. Costs a little money for each new or changed text |
| `ollama` | `bge-m3` | `OLLAMA_URL`, about 1.3 GB of memory, and once `ollama pull bge-m3` |

With `ollama`, the model stays in memory all the time, because a question waits at most 2 seconds for its vector
(`EMBEDDING_TIMEOUT`) and loading the model takes longer. Without the vector in time, only the words are searched.

The vectors are made in the background. New and changed books follow within seconds. With another provider or model, all
vectors are made again. **Switch off:** empty `EMBEDDING_PROVIDER`.

When the service fails, the server tries again by itself, first after a minute, then less and less often, and at least once a
day. With `ollama`, it also continues at most about 10 minutes after Ollama works again. The reason is in the log:

```sh
docker compose logs api | grep -i vector
```

This shows how many texts are ready:

```sh
docker compose exec -T db psql -U oldbook -c "SELECT status, count(*) FROM knowledge_document GROUP BY status"
```

## Reset the owner password

```sh
docker compose run --rm api --command=set-owner --username=owner
```

This replaces the username and the password, and signs out the owner everywhere.

## Help a customer who forgot the password

With [emails](#emails-about-orders) turned on, customers help themselves: "Quên mật khẩu?" sends a link to the verified
email address of the account. It works once, for 30 minutes. If an account has no verified address, or emails are off,
the customer calls you. Nobody can look up a password, not even the owner.

1. Ask for the phone number of the account and end the call.
2. In the owner area, open "Khách hàng", search for the phone number and open the customer.
3. **Call that number back yourself.** Continue only with the person who answers there. This call is the only proof that
   the account belongs to them. Never send the password in a message or give it to someone who called you.
4. Create the temporary password and read it out. It is shown only once. The customer may type small letters and leave
   out the hyphens.
5. The customer signs in with it and chooses a new password. Until then, the account stays closed, also for Google.

Customers who signed up with Google have no password, unless they created one in the account. Without one, they get help
from Google. An email address or a nickname is no proof, because anyone can know them. The same is true for an email from the customer.

The temporary password works for 24 hours. If it is lost or too old, create another one, which replaces it. Creating one
signs the customer out everywhere and ends the pause after too many failed attempts for that account.

## When a customer deletes the account

The account, its saved address and its sign-ins disappear from the store at once. The orders stay, because the store
needs them, and become guest orders.

**Backups made earlier still contain the account.** `backup.sh` deletes them after 14 days, or after `KEEP_DAYS`.
Copies on another computer are not deleted by that, so remove those on the same schedule. If you restore a backup,
accounts that were deleted after it was made come back. Customers can delete them again themselves. For a customer who
asks you to do it:

```sh
docker compose exec db psql -U oldbook -c "DELETE FROM customer WHERE phone = '0900000123'"
```

## Back up and restore

**Back up.** `./backup.sh` saves the database and all photos in a new folder under `backups/`. The store stays open.
The script reads both files again before it finishes. If something fails, the folder keeps the name `.unfinished` and must
not be used. Backups older than 14 days are deleted. To keep them longer, set `KEEP_DAYS`. For a daily backup at 02:00, add this
to `crontab -e`, on a server with `sudo crontab -e`:

```
0 2 * * * /opt/oldbook/backup.sh > /opt/oldbook/backup.log 2>&1
```

The time is in the time zone of the server, which `timedatectl` shows. Many servers use UTC. Then `0 19 * * *` is 02:00 in
Vietnam. If `crontab` is missing, install it with `sudo apt install --no-install-recommends cron`.

**Keep a copy on your own computer.** A backup on the same server is lost together with the server. Put `copy-backup.sh`
into a folder on your computer and run it there at least once a week. On Windows, use Git Bash:

```sh
sh copy-backup.sh you@your-server
```

- It copies the newest backup into `oldbook-backups` and compares the checksums of both sides. A copy that is not complete
  keeps the name `.unfinished`.
- After that, it deletes copies that are older than 14 days, or `KEEP_DAYS`. Without a new copy, nothing is deleted.
- If the server is lost, everything since the last copy is lost. So run it more often when many orders come in.
- **Encryption:** SSH encrypts the way to your computer. The files themselves are not encrypted, and contain customers'
  names, phone numbers and addresses. So the disk must be encrypted: on Windows, switch on "Device encryption" or
  BitLocker. Keep the folder out of OneDrive and other shared folders.

On the server, your user can read the backups but not delete them. So protect your SSH key with a passphrase: whoever has
the key can read the backups too.

Also keep a copy of `.env` in a password manager, because the backup does not contain it.

**Restore.** Always restore into a new, empty installation:

1. Do steps 1 to 3 of [Install](#install), with at least the same `SERVER_VERSION` as before. Do not start the store.
2. Copy the backup folder into `backups/` and run:

   ```sh
   ./restore.sh backups/2027-01-31-020000
   docker compose up -d --wait
   ```

3. Sign in with the username and password from the time of the backup. Check the newest orders and some photos.

Try this once before you open the store to customers, and then every 3 months, on your own computer. Leave the mail
settings empty, so no customer gets an email. Delete this installation afterwards with `docker compose down --volumes`
**in its own folder**, and then the folder, because both contain customers' data.

## Check the store

```sh
docker compose ps                                # All parts run, and db and api are "healthy"
curl -fsS https://books.example.com/api/health   # "UP" means that the server and the database work
docker compose logs --tail 100 api               # Messages of the server. Also: web, db
```

[Look into the logs without Grafana](#look-into-the-logs-without-grafana) shows more ways. After a restart of the server,
all parts start by themselves.

## Protect the server

These steps are for Ubuntu.

- Sign in with an SSH key only. Set `PasswordAuthentication no` and `PermitRootLogin no` in `/etc/ssh/sshd_config`.
  Before you close the old session, check that you can sign in with a new one.
- Open only the ports for SSH and the website: `ufw allow OpenSSH`, `ufw allow 80/tcp`, `ufw allow 443/tcp`, then
  `ufw enable`. Docker opens the ports in `compose.yaml` past this firewall. Only the website has any, so do not add
  ports to the database or the server.
- Turn on automatic security updates: `apt install unattended-upgrades`, then
  `dpkg-reconfigure -plow unattended-upgrades`.
- Every month: install the remaining updates, restart the server, check free disk space with `df -h`, update the
  database and web server images (`docker compose pull db`, and build the website again with `--pull`), and look at the
  last backup.
- To hear about problems by email, set up the [alerts](#alerts-and-regular-checks).

## Alerts and regular checks

A server that is off cannot report anything. So the alerts come from two sides:

| From | Alerts |
|---|---|
| Outside: [UptimeRobot](https://uptimerobot.com) | The store cannot be reached |
| Outside: [Healthchecks.io](https://healthchecks.io) | The backup failed or is missing. The monitoring is silent, or the certificate ends soon |
| The [monitoring](#monitoring) on the server | Everything else: errors, slow answers, database, disk, memory |

Both outside services have a free plan. **Without this setup, no alert reaches you.** It needs a server with a public
address, so there is nothing to set up on your own computer.

### Set up

1. Switch on the [monitoring](#monitoring) and its [alerts by email](#alerts-by-email).
2. At UptimeRobot, create one check of the type HTTP for `https://your-address/api/health`, every 5 minutes, with your email
   address.
3. At Healthchecks.io, create two checks. Each has its own address, which contains a secret ID. Keep both only on the
   server.

   | Check | Period | Grace time |
   |---|---|---|
   | Backup | Every day at 02:00, in the time zone of the server (`timedatectl` shows it) | 2 hours |
   | Monitoring | 10 minutes | 20 minutes |

4. Put both lines in `sudo crontab -e`. The first replaces the line of the daily backup. It also sends the result, 0 for success:

   ```
   0 2 * * * /opt/oldbook/backup.sh > /opt/oldbook/backup.log 2>&1; curl -fsS -m 10 --retry 5 -o /dev/null "https://hc-ping.com/secret-id-of-backup/$?"
   */10 * * * * /opt/oldbook/check-monitoring.sh https://hc-ping.com/secret-id-of-monitoring > /opt/oldbook/check-monitoring.log 2>&1
   ```

5. Try the alerts before you open the store. Each problem has to arrive as an email:
   - Stop the database for 10 minutes with `docker compose stop db`, then start it with `docker compose start db`.
   - Run the line of the backup once with the store open, and once with the database stopped.
   - Leave out one night's backup.
   - Stop Grafana for 40 minutes with `docker compose stop grafana`, then start it again.

### What to do

| Email | What to do |
|---|---|
| Store unreachable | See the steps below |
| The disk is almost full | `docker system df` shows what uses the space. `docker images` shows images of old versions. Remove them by name with `docker image rm`. Look at `backups/` as well. If that is not enough, get a larger disk |
| The server has little memory left | "Infrastructure" shows which part grew. Restart it, for example `docker compose restart api`. If this happens often, the server is too small |
| Customers see errors | Open "Application Overview" and read "Newest errors". If it began right after an update, [roll back](#update-and-roll-back) |
| The store is slow | "Slowest addresses" shows which pages. Look at the processor in "Infrastructure". If one part uses it all, restart that part |
| Java memory is almost full | `docker compose restart api`. If it comes back within days, the store has a fault or needs more memory |
| The database does not answer | `docker compose ps db` and `docker compose logs --tail 100 db`. Check the disk with `df -h`, then `docker compose restart db` |
| A part of the store is in trouble | `docker compose logs --tail 100` with the name from the email. Restarting it helps for now |
| Measurements are missing | "store": the server does not run, see the steps below. Another name: `docker compose up -d --wait` starts missing parts |
| Monitoring silent | Run the line of `check-monitoring.sh` from `crontab` yourself. It stops at the part that does not work. If Grafana and Prometheus work, look at the certificate with `docker compose logs web` |
| Backup failed or missing | Read `backup.log`, solve the cause and run `./backup.sh`. If the server was off, check that `cron` runs again |
| Certificate expires soon | `docker compose logs web`. Usually the domain or port 80 cannot be reached |

When the store cannot be reached:

1. Open it yourself. If it works, look again later.
2. If you cannot connect to the server, look at it in the panel of its provider and restart it there.
3. `docker compose ps` shows which part is stopped or unhealthy. Read its last lines, for example
   `docker compose logs --tail 100 api`.
4. Check the disk with `df -h`. A full disk often stops the database.
5. Restart the part, for example `docker compose restart api`. If the problem began right after an update,
   [roll back](#update-and-roll-back).
6. Only if the data is damaged, [restore](#back-up-and-restore) the newest backup into a new installation.

### Find the cause of a problem

1. Open Grafana and choose the time of the problem at the top right.
2. **Application Overview:** when did it begin? Did requests fail, or were they only slow? "Newest errors" often names the
   cause.
3. **JVM and Database:** if the database was not reachable or requests waited for a connection, look for the cause there.
4. **Infrastructure:** was the processor, the memory or the disk full? Did a part start again?
5. "Logs of the same time" shows everything the server wrote. An update in the minutes before is the most likely cause.

### Silence alerts during planned work

Before a long repair or a load test: in Grafana, open "Alerting", "Silences", "Add silence". Set the end, and as label
`grafana_folder` = `Alerts`. The outside checks keep working. An ordinary update needs no silence.

### Look into the logs without Grafana

The logs contain no personal details.

```sh
docker compose logs --since 24h api | grep -E "ERROR|WARN"              # Problems of the last day
docker compose logs --since 24h api | grep -E " 5[0-9][0-9] [0-9]+ms"   # Failed requests
docker compose logs --since 7d api | grep "was not sent"                # Emails that failed
docker compose logs --tail 100 db                                       # The database
```

### Every month

Together with the updates, about 10 minutes:

- In "Infrastructure", look at memory and disk of the last 15 days. Is something growing?
- Look for failed emails: in Grafana, "Explore", "Loki", `{service="api"} |= "was not sent"`. No alert covers them.
- Check that the copy of the backups on your other computer is from the last days. No alert covers it either.
- New versions of the monitoring come with an update of `compose.yaml`. Do not change them on the server.

## Monitoring

Optional, for the server of a real store. Six more programs measure the store and the server and keep all logs. You see
them in Grafana, from any device.

| Part | Task |
|---|---|
| Prometheus | Keeps the measurements for 15 days, or less if they need more than 2 GB |
| Loki | Keeps the logs of all parts for 14 days, also after an update |
| Alloy | Sends the logs to Loki |
| Node Exporter, cAdvisor | Measure the server and every container |
| Grafana | Shows everything |

In a test on 2027-01-02 they used up to 660 MB of memory together, on a development computer. Their limits allow about
1.5 GB, because the use grows with the days. They need about 7 GB of disk at most. A server with 2 GB is too small. Their data is not in the
backup, because the store does not need it.

### Switch on

1. Create a key with `openssl rand -hex 32` and a password with `openssl rand -hex 24`. Keep the password in your
   password manager.
2. In `.env`, set `METRICS_KEY` to the key, `GRAFANA_PASSWORD` to the password, and `COMPOSE_PROFILES=monitoring`.
3. Run `docker compose up -d --wait`. The first time, it downloads the six programs, which need about 3.6 GB of disk.
4. Grafana is private: it can be reached only on the server itself. On your own computer, open a connection and leave it
   open:

   ```sh
   ssh -N -L 3000:localhost:3000 you@your-server
   ```

   Then open <http://localhost:3000> and sign in with the name `owner` and the password.

Grafana opens with **Application Overview**: whether the store works, and what customers notice. The buttons at the top lead to
**JVM and Database**, to **Infrastructure**, and to the logs of the same time. The dashboards come from the files in
`monitoring/grafana/dashboards`. Changes in the browser cannot be saved.

To read the logs, open "Explore", choose "Loki" and search for `{service="api"}`. The other names are those in
`compose.yaml`: `web`, `db` and so on.

No other part of the monitoring can be reached from outside. Do not add ports to them.

### Alerts by email

Set `ALERT_EMAIL` in `.env` to your address and run `docker compose up -d --wait`. The emails use the mail settings of the
store, see [Emails about orders](#emails-about-orders). You get one when

- at least 5 requests and more than 5% fail within 10 minutes
- one of 20 requests needs longer than 2 seconds, for 10 minutes. The AI assistant does not count, it is slow by nature
- the memory of Java stays above 85% for 10 minutes
- the database does not answer for 2 minutes
- a disk is more than 85% full, or the server has less than 10% of its memory left for 15 minutes
- a part uses more than 90% of its memory for 15 minutes, or starts 3 times within an hour
- measurements are missing for 10 minutes

A second email follows when everything is fine again. A problem that lasts is repeated once a day. [What to do](#what-to-do)
has a line for each of them. The emails contain no data of customers.

**When the monitoring itself stops**, it cannot send an email. Then the messages of `check-monitoring.sh` to Healthchecks.io
stop as well, and Healthchecks.io sends you one. [Set up](#set-up) shows how to switch it on.

### A public address for Grafana

Only if you need the dashboards without SSH, for example on a phone. Everybody can then try to open this address, so it
has an extra password before Grafana, and always uses HTTPS.

1. Point a second domain name at the server, for example `monitor.example.com`.
2. Create another password with `openssl rand -hex 24`, and turn it into the value for `MONITOR_LOGIN`:

   ```sh
   printf 'owner:%s' 'the-extra-password' | base64 -w 0
   ```

3. Set `MONITOR_ADDRESS` and `MONITOR_LOGIN` in `.env`, and run `docker compose up -d --wait`.
4. Open `https://monitor.example.com`. The browser asks for the extra password, with the name `owner`. Then Grafana asks for
   its own. Strangers see only "Sign in first."

### Change a password

- The extra one: change `MONITOR_LOGIN` in `.env` and run `docker compose up -d --wait`.
- The one of Grafana: `GRAFANA_PASSWORD` counts only at the first start. Change it in Grafana at "Profile", or if you forgot
  it: `docker compose exec grafana grafana cli admin reset-admin-password 'the-new-password'`

### Switch off

The store keeps running without the monitoring. Stop its parts first, then change `.env`:

```sh
docker compose rm -sf grafana prometheus loki alloy cadvisor node-exporter
```

Remove `monitoring` from `COMPOSE_PROFILES`, empty `MONITOR_ADDRESS`, and run `docker compose up -d --wait`. The collected
measurements and logs stay. To delete them as well, remove the volumes that end with `_prometheus`, `_loki`, `_alloy` and
`_grafana` **by name**, and never the other ones: `_db`, `_photos` and `_certificates` belong to the store.

## Memory

Measured with one store: the server on 2026-12-30, the other parts on 2026-12-27. During the test of the server, photos of
60 megapixels were uploaded without a pause, 60 visitors loaded pages, and three asked the AI assistant, all at once.

| Part | Highest use | Limit |
|---|---|---|
| Server | 1,171 MB | 1,200 MB |
| Database | 131 MB | 256 MB |
| Website | 51 MB | 128 MB |
| **Total** | **1,353 MB** | **1,584 MB** |

The [monitoring](#monitoring) is not included. It gets up to 1.5 GB more.

Ollama is not included either. It gets up to 4 GB more and needs a server with 4 cores and at least 8 GB.

One store fits on a server with 2 GB, which leaves about 400 MB for the system. The test ran on a development computer,
not on such a server. Add 2 GB of swap as a safety margin:

```sh
fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
echo '/swapfile none swap sw 0 0' >> /etc/fstab
```
