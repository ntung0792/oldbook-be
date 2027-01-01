#!/bin/sh
# Saves the database and the photos of this installation in a new folder under backups/.
set -eu
cd "$(dirname "$0")"
# The group of the folder backups/ may read the backups, for a copy on another computer. Nobody else can. See README.md.
umask 027

name=$(date +%Y-%m-%d-%H%M%S)
folder=backups/$name
mkdir -p "$folder.unfinished"

# The database comes first. A photo that is removed from a book stays on disk for another day, so every photo in this
# copy of the database is still there. Logins are left out, so a restore never brings back one that has ended.
docker compose exec -T db pg_dump -U oldbook -Fc \
	--exclude-table-data=login --exclude-table-data=refresh_token --exclude-table-data='spring_session*' \
	oldbook > "$folder.unfinished/database.dump"
# A photo may arrive meanwhile. tar then ends with 1, and the copy is still complete. Real errors end with 2.
docker compose run --rm -T --no-deps --entrypoint sh api -c 'tar -C /photos -cf - . || [ $? -eq 1 ]' \
	> "$folder.unfinished/photos.tar"

# Reads both files from beginning to end. A damaged one stops the script, and the folder stays unfinished.
docker compose exec -T db pg_restore -f /dev/null < "$folder.unfinished/database.dump"
tar -tf "$folder.unfinished/photos.tar" > /dev/null

mv "$folder.unfinished" "$folder"
echo "Saved in $folder"

# Older backups are deleted only after a new one succeeded.
find backups -mindepth 1 -maxdepth 1 -type d -mtime +"${KEEP_DAYS:-14}" -exec rm -r {} +
