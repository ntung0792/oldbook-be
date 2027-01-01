#!/bin/sh
# Tests who can read and change an installation that belongs to root, as in "On a server with a domain" in README.md.
# Runs on Linux as root, with stand-ins for Docker and SSH: sudo sh src/test/deploy/permissions.sh
set -u
umask 022
source=$(cd "$(dirname "$0")/../../../deploy" && pwd)
work=$(mktemp -d)
chmod 755 "$work"
trap 'rm -rf "$work"' EXIT
store=$work/oldbook
failed=0

# The user of the server and a stranger. Both have no other group, so also not "docker".
you=12345
as_you() { setpriv --reuid=$you --regid=$you --clear-groups "$@" 2> /dev/null; }
as_stranger() { setpriv --reuid=23456 --regid=23456 --clear-groups "$@" 2> /dev/null; }

check() { # description, expected, actual
	if [ "$2" = "$3" ]; then echo "ok      $1"; else echo "FAILED  $1: expected '$2', got '$3'"; failed=1; fi
}
allowed() { description=$1; shift; "$@" > /dev/null; check "$description" 0 $?; }
refused() { description="refused: $1"; shift; if "$@" > /dev/null; then check "$description" refused allowed; else check "$description" refused refused; fi; }
rights() { stat -c '%u:%g %a' "$1"; }

mkdir "$work/bin"
cat > "$work/bin/docker" <<'END'
#!/bin/sh
case "$*" in
*pg_dump*) echo database ;;
*"compose run"*) tar -C "$(dirname "$0")" -cf - docker ;;
*pg_restore*) cat > /dev/null ;;
esac
END
printf '#!/bin/sh\nfor command; do :; done\nexec sh -c "$command"\n' > "$work/bin/ssh"
chmod 755 "$work/bin/docker" "$work/bin/ssh"
PATH=$work/bin:$PATH

# The download, with another owner and rights that are too open.
mkdir -p "$work/download/oldbook-be-1"
cp -r "$source" "$work/download/oldbook-be-1/deploy"
chown -R $you:$you "$work/download"
find "$work/download" -type f -exec chmod 666 {} +
find "$work/download" \( -type d -o -name "*.sh" \) -exec chmod 777 {} +
unpack() {
	tar -C "$work/download" -cz oldbook-be-1 | tar -xz -C "$store" \
		--strip-components=2 --no-same-owner --no-same-permissions oldbook-be-1/deploy
}

# The commands of the guide.
install -d -o root -g root -m 755 "$store"
unpack
cd "$store" || exit 1
install -o root -g root -m 600 .env.example .env
install -d -o root -g $you -m 2750 backups

sed -i 's/^SERVER_VERSION=.*/SERVER_VERSION=1/; s/^WEBSITE_VERSION=.*/WEBSITE_VERSION=1/; s/^SITE_ADDRESS=.*/SITE_ADDRESS=x/' .env
mkdir backups/2020-01-01-020000
touch -d '30 days ago' backups/2020-01-01-020000
allowed "root updates the store, with a backup" ./update.sh 2 2
unpack
backup=backups/$(ls backups)

check "the folder" "0:0 755" "$(rights .)"
for script in *.sh; do check "$script" "0:0 755" "$(rights "$script")"; done
check "compose.yaml" "0:0 644" "$(rights compose.yaml)"
check ".env after an update and new files" "0:0 600 2" "$(rights .env) $(sed -n 's/^SERVER_VERSION=//p' .env)"
check "backups" "0:$you 2750" "$(rights backups)"
check "a backup" "0:$you 2750" "$(rights "$backup")"
for file in database.dump photos.tar; do check "$file" "0:$you 640" "$(rights "$backup/$file")"; done
check "root deletes old backups" 1 "$(ls backups | wc -l)"

install -d -o $you -g $you "$work/computer"
cd "$work/computer" || exit 1
allowed "you copy a backup" as_you sh "$store/copy-backup.sh" you@server "$store"
check "the copy is complete" "database.dump photos.tar" "$(echo $(ls "oldbook-$backup"))"
cd "$store" || exit 1

refused "you read .env" as_you cat .env
refused "you change .env" as_you sh -c 'echo >> .env'
refused "you replace .env" as_you mv -f "$work/computer/oldbook-$backup/database.dump" .env
for script in *.sh compose.yaml; do refused "you change $script" as_you sh -c "echo >> $script"; done
refused "you replace a script" as_you rm -f backup.sh
refused "you add a file" as_you touch new
refused "you change a backup" as_you sh -c "echo >> $backup/database.dump"
refused "you delete a file of a backup" as_you rm -f "$backup/photos.tar"
refused "you rename a backup" as_you mv "$backup" backups/other
refused "you add a backup" as_you mkdir backups/2099-01-01-020000
refused "you change the rights of a backup" as_you chmod 777 "$backup"
refused "a stranger sees the backups" as_stranger ls backups
refused "a stranger reads a backup" as_stranger cat "$backup/database.dump"
refused "a stranger reads .env" as_stranger cat .env
check "after all this, the backup is unchanged" "database.dump photos.tar" "$(echo $(ls "$backup"))"

exit $failed
