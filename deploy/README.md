# Installing and running a store

This folder runs a complete store with Docker Compose: the website, the server and the database. You need Docker with
Compose, and a terminal. Run every command in the folder of the installation, unless a step says otherwise.

- [Build the images](#build-the-images)
- [Install](#install)
- [Update and roll back](#update-and-roll-back)
- [Reset the owner password](#reset-the-owner-password)
- [Reset the demo every week](#reset-the-demo-every-week)
- [Back up and restore](#back-up-and-restore)
- [Protect the server](#protect-the-server)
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

To copy the images to a server:

```sh
docker save oldbook-be:$SERVER oldbook-fe:$WEBSITE | gzip | ssh you@your-server 'gunzip | docker load'
```

If your computer and the server have different processors, for example a Mac with Apple silicon and an Intel server,
add `--platform linux/amd64` to both build commands.

## Install

1. Make a new folder for the installation, for example `/opt/oldbook-demo`. Copy all files of this folder into it,
   including the hidden file `.env.example`.
2. Create the settings file, which only you can read:

   ```sh
   cp .env.example .env
   chmod 600 .env
   ```

3. Fill in `.env`. The file explains every setting. **`STORE_MODE` cannot be changed after the first start.**
   For a public address, first point the domain name at the server.
4. Start the store. This takes up to a minute or two:

   ```sh
   docker compose up -d --wait
   ```

5. Create the owner account.
   - **Demo:** this also adds the sample books. The username and password come from `.env`.

     ```sh
     docker compose run --rm reset-demo
     ```

   - **Real store:** the command asks for a password of at least 12 characters.

     ```sh
     docker compose run --rm api --command=set-owner --username=owner
     ```

6. Open the address and sign in at `/quan-ly`. In a real store, fill in the store settings first. Customers can order
   only after that.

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
`localhost`, so use a private window for the second store. On the internet, give a real store its own server.

## Update and roll back

1. In a real store, make a backup first: `./backup.sh`
2. Build the new images and copy them to the server.
3. Write down the old `SERVER_VERSION` and `WEBSITE_VERSION` in `.env`, then replace them with the new ones.
4. Run `docker compose up -d --wait`. The store is away for up to a minute. Database changes run by themselves.

After the update that adds customer accounts, the owner has to sign in again once.

To roll back, put the old versions back in `.env` and run the same command. The older server also works with the newer
database, unless the notes of an update say otherwise. In that case, restore the backup from step 1.

If `compose.yaml` or a script changed as well, copy the new files into the folder. Keep your `.env`.

## Reset the owner password

```sh
docker compose run --rm api --command=set-owner --username=owner
```

This replaces the username and the password, and signs out the owner everywhere. In a demo, change the
password in `.env` instead and run the weekly reset by hand. Otherwise the next reset brings the old password back.

## Reset the demo every week

The reset deletes all orders and changes, and puts the sample books back. It refuses to work on a real store. The
store stays open meanwhile.

Open the schedule with `crontab -e` and add this line, with your folder. It runs every Monday at 03:00 server time:

```
0 3 * * 1 cd /opt/oldbook-demo && docker compose run --rm -T reset-demo > reset.log 2>&1
```

`reset.log` shows how the last reset went.

## Back up and restore

A demo needs no backup, because the reset creates its data again.

**Back up.** `./backup.sh` saves the database and all photos in a new folder under `backups/`. The store stays open.
Backups older than 14 days are deleted. To keep them longer, set `KEEP_DAYS`. For a daily backup at 02:00, add this
to `crontab -e`:

```
0 2 * * * /opt/oldbook-real/backup.sh > /opt/oldbook-real/backup.log 2>&1
```

**Keep a copy somewhere else.** A backup on the same server is lost together with the server. Run this on another
computer every day:

```sh
rsync -a you@your-server:/opt/oldbook-real/backups/ oldbook-backups/
```

Backups contain customers' names, phone numbers and addresses. Keep them where only you can read them. Also keep a copy
of `.env` in a password manager, because the backup does not contain it.

**Restore.** Always restore into a new, empty installation:

1. Do steps 1 to 3 of [Install](#install), with the same `STORE_MODE` and at least the same `SERVER_VERSION` as before.
   Do not start the store.
2. Copy the backup folder into `backups/` and run:

   ```sh
   ./restore.sh backups/2027-01-31-020000
   docker compose up -d --wait
   ```

3. Sign in with the username and password from the time of the backup. Check the newest orders and some photos.

Try this once before you open a real store, and again from time to time.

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
  last backup or reset.
- To check the store from outside, use a free uptime service on `https://your-address/api/health`.

`docker compose logs api` shows errors. The logs contain no personal details.

## Memory

Measured on 2026-12-27 with one demo store. During the test, photos of 60 megapixels were uploaded without a pause,
8 visitors loaded the book list without a pause, and the demo reset ran at the same time.

| Part | Highest use | Limit |
|---|---|---|
| Server | 889 MB | 1,000 MB |
| Database | 131 MB | 256 MB |
| Website | 51 MB | 128 MB |
| Demo reset, while it runs | 364 MB | 512 MB |
| **Total** | **1,435 MB** | **1,896 MB** |

One store fits on a server with 2 GB, which leaves about 600 MB for the system. The test ran on a development computer,
not on such a server. Add 2 GB of swap as a safety margin:

```sh
fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
echo '/swapfile none swap sw 0 0' >> /etc/fstab
```
