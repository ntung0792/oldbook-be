#!/usr/bin/env bash
# Replaces ALL books and covers with those in a backup. Usage: ./restore.sh backups/oldbook-....tar
set -euo pipefail
cd "$(dirname "$0")"
file=${1:?Usage: ./restore.sh backups/oldbook-YYYYMMDD-HHMMSS.tar}
[ -f "$file" ] || { echo "No such file: $file"; exit 1; }
read -r -p "This replaces every book and cover with $file. Type YES to go on: " answer
[ "$answer" = YES ] || { echo "Nothing was changed."; exit 1; }

docker compose up -d --wait db
docker compose stop backend backup
name=$(basename "$file")
[ -f "backups/$name" ] || cp "$file" "backups/$name"
docker compose run --rm -T --no-deps -v oldbook_photos:/restore/photos --entrypoint bash backup -euo pipefail -c '
  work=$(mktemp -d)
  tar -C "$work" -xf "/backups/'"$name"'"
  dropdb --if-exists oldbook
  createdb oldbook
  pg_restore --exit-on-error --no-owner --dbname=oldbook "$work/database.dump"
  find /restore/photos -mindepth 1 -delete
  tar -C /restore -xf "$work/photos.tar"'
docker compose up -d --wait
echo "Restored from $name"
