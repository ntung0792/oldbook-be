#!/bin/sh
# Run this on your own computer, not on the server. Copies the newest backup from the server into the folder
# oldbook-backups here: sh copy-backup.sh you@your-server [/opt/oldbook]
set -eu
umask 077

server=${1:?Give the server, for example you@your-server}
from=${2:-/opt/oldbook}/backups
to=oldbook-backups
# Gives up when the server does not answer, also in the middle of a copy.
on_server() { ssh -o ConnectTimeout=15 -o ServerAliveInterval=15 "$server" "$1"; }

# A name without "unfinished" is a complete backup.
if ! list=$(on_server "ls $from"); then
	echo "The backups on the server could not be read. Nothing was copied." >&2
	exit 1
fi
name=$(echo "$list" | grep -E '^[0-9]{4}-[0-9]{2}-[0-9]{2}-[0-9]{6}$' | tail -n 1)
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
on_server "tar -C $from/$name -cf - database.dump photos.tar" | tar -C "$to/$name.unfinished" -xf -

# The same checksum on both sides means that the copy is complete and unchanged.
# First all checksums have to arrive: with only one, the other file would not be checked.
sums=$(on_server "cd $from/$name && sha256sum database.dump photos.tar")
echo "$sums" | (cd "$to/$name.unfinished" && sha256sum -c -)
mv "$to/$name.unfinished" "$to/$name"
echo "Copied to $to/$name"

# Older copies are deleted only after a new one succeeded.
find "$to" -mindepth 1 -maxdepth 1 -type d ! -name "$name" -mtime +"${KEEP_DAYS:-14}" -exec rm -r {} +
