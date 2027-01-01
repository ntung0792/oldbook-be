#!/bin/sh
# Starts other versions of the store: ./update.sh SERVER_VERSION WEBSITE_VERSION
# Makes a backup first. If the new versions do not work, the old ones are started again. Use it for a rollback as well.
set -eu
cd "$(dirname "$0")"

new_server=${1:?Give the version of the server}
new_website=${2:?Give the version of the website as well}

setting() { sed -n "s/^$1=//p" .env; }
set_versions() { sed -i "s/^SERVER_VERSION=.*/SERVER_VERSION=$1/; s/^WEBSITE_VERSION=.*/WEBSITE_VERSION=$2/" .env; }
# Opens the home page and asks for the books, through the web server, the server and the database. It does not look at the
# certificate.
works() {
	address=$(setting SITE_ADDRESS)
	case $address in http*) ;; *) address=https://$address ;; esac
	docker compose exec -T api curl -fsSk --fail-early -m 20 --connect-to ::web: -o /dev/null "$address/" -o /dev/null "$address/api/books"
}
# These versions come before those in .env, which always names the versions that worked last. So nothing is forgotten when
# the connection breaks meanwhile.
start() { SERVER_VERSION=$1 WEBSITE_VERSION=$2 docker compose up -d --wait --wait-timeout 300 && works; }

exec 9> .update.lock
if ! flock -n 9; then
	echo "Another update is still running. Nothing was changed." >&2
	exit 1
fi

old_server=$(setting SERVER_VERSION)
old_website=$(setting WEBSITE_VERSION)
for image in "oldbook-be:$new_server" "oldbook-fe:$new_website"; do
	if ! docker image inspect "$image" > /dev/null 2>&1; then
		echo "The image $image is not on this server. Nothing was changed." >&2
		exit 1
	fi
done

./backup.sh

echo "To go back later: ./update.sh $old_server $old_website"
if start "$new_server" "$new_website"; then
	set_versions "$new_server" "$new_website"
	echo "The store works with the new versions."
	exit
fi

echo "The new versions do not work. These are their last messages:" >&2
docker compose logs --tail 30 api web >&2 || true
if start "$old_server" "$old_website"; then
	echo "The update failed. The store works again with the old versions." >&2
else
	echo "The update failed, and the old versions do not work either. Look at: docker compose ps" >&2
fi
exit 1
