#!/bin/sh
# Fills a new, empty installation from a backup: ./restore.sh backups/2027-01-31-030000
set -eu
cd "$(dirname "$0")"

folder=${1:?Give the folder of the backup}
if [ ! -f "$folder/database.dump" ] || [ ! -f "$folder/photos.tar" ]; then
	echo "$folder is not a complete backup" >&2
	exit 1
fi

docker compose up -d --wait db
tables=$(docker compose exec -T db psql -U oldbook -Atc \
	"SELECT count(*) FROM pg_tables WHERE schemaname = 'public'" oldbook)
if [ "$tables" != 0 ]; then
	echo "This installation already has data. Nothing was changed." >&2
	exit 1
fi

# Photos first: if this stops halfway, the database is still empty and the script can run again.
docker compose run --rm -T --no-deps --entrypoint tar api -C /photos -xf - < "$folder/photos.tar"
docker compose exec -T db pg_restore -U oldbook -d oldbook --single-transaction --exit-on-error \
	< "$folder/database.dump"
echo "Restored. Start the store with: docker compose up -d --wait"
