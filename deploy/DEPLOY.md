# Running the site on a server

Needs a Linux server (2 GB memory or more) with Docker, Git, and a domain pointing to it. Open only ports 22, 80 and 443 in the firewall.

## First installation

```
git clone -b mvp <oldbook-be address> && git clone -b mvp <oldbook-fe address>
cd oldbook-be/deploy
cp .env.example .env && chmod 600 .env   # fill in; set SITE_ADDRESS and BIND_ADDRESS=0.0.0.0
```

Keep the site private until launch. Make a hash, then create `private/private.caddy`:

```
docker run --rm -it caddy:2-alpine caddy hash-password
```

```
basic_auth {
	xem-truoc <the hash>
}
```

Then run `./update.sh`.

## Everyday tasks

| Task | Command, in `oldbook-be/deploy` |
|---|---|
| Update | `git pull && git -C ../../oldbook-fe pull && ./update.sh` |
| Go back to an earlier version | `git checkout <commit>`, the same in `oldbook-fe`, then `./update.sh`. If a database script was added since, also restore the backup made before the update |
| Back up now | `docker compose run --rm backup now` |
| Restore | `./restore.sh backups/<file>` |
| Download a backup, from your computer | `scp <server>:oldbook-be/deploy/backups/<file> .` |
| Switch the chatbot off | Set `ASSISTANT_ENABLED=false` in `.env`, then `docker compose up -d` |
| Open to the public | Delete `private/private.caddy`, then `docker compose restart caddy` |
| Logs | `docker compose logs --tail 100 backend` |
| Site shows error 502 | `docker compose ps`, then the logs of `backend` and `web`. Caddy logs nothing about requests, because that would keep readers' addresses |

Backups are made every night at 02:00 Vietnam time and kept 7 days on the server. If the server is lost, only copies you downloaded survive. A deleted book stays in backups for up to 7 days.
