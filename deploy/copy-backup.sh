#!/bin/sh
# Run this on your own computer, not on the server. Copies the newest backup from the server into the folder
# oldbook-backups here: sh copy-backup.sh you@your-server [/opt/oldbook]
set -eu
umask 077

server=${1:?Give the server, for example you@your-server}
from=${2:-/opt/oldbook}/backups
to=oldbook-backups

# A name without "unfinished" is a complete backup.
name=$(ssh "$server" "ls $from" | grep -E '^[0-9]{4}-[0-9]{2}-[0-9]{2}-[0-9]{6}$' | tail -n 1)
if [ -z "$name" ]; then
	echo "There is no backup on the server." >&2
	exit 1
fi
if [ -d "$to/$name" ]; then
	echo "You already have the newest backup, $name"
	exit
fi

mkdir -p "$to"
rm -rf "$to/$name.unfinished"
mkdir "$to/$name.unfinished"
ssh "$server" "tar -C $from/$name -cf - database.dump photos.tar" | tar -C "$to/$name.unfinished" -xf -

# The same checksum on both sides means that the copy is complete and unchanged.
ssh "$server" "cd $from/$name && sha256sum database.dump photos.tar" | (cd "$to/$name.unfinished" && sha256sum -c -)
mv "$to/$name.unfinished" "$to/$name"
echo "Copied to $to/$name"

# Older copies are deleted only after a new one succeeded.
find "$to" -mindepth 1 -maxdepth 1 -type d ! -name "$name" -mtime +"${KEEP_DAYS:-14}" -exec rm -r {} +
