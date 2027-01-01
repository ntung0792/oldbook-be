#!/bin/sh
# Tests deploy/update.sh and deploy/copy-backup.sh on Linux, with stand-ins for Docker and SSH. Nothing real is started:
# sh src/test/deploy/scripts.sh [folder of the scripts]
set -u
scripts=$(cd "${1:-$(dirname "$0")/../../../deploy}" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
failed=0

check() { # description, expected, actual
	if [ "$2" = "$3" ]; then echo "ok      $1"; else echo "FAILED  $1: expected '$2', got '$3'"; failed=1; fi
}

# The stand-in for Docker. A version "bad" does not start, "blank" starts but shows nothing, "slow" needs 3 seconds.
mkdir "$work/bin"
cat > "$work/bin/docker" <<'END'
#!/bin/sh
case "$*" in
"compose up"*)
	# As Docker Compose does it: a variable of the shell comes before the one in .env.
	server=${SERVER_VERSION:-$(sed -n 's/^SERVER_VERSION=//p' .env)}
	echo "$server ${WEBSITE_VERSION:-$(sed -n 's/^WEBSITE_VERSION=//p' .env)}" > running
	case "$server" in bad) exit 1 ;; slow) sleep 3 ;; esac ;;
"compose exec"*curl*) ! grep -q blank running ;;
esac
END
chmod +x "$work/bin/docker"

store() { # a store that runs version 1
	rm -rf "$work/store"
	mkdir "$work/store"
	cd "$work/store" || exit 1
	cp "$scripts/update.sh" .
	printf '#!/bin/sh\nexit %s\n' "${1:-0}" > backup.sh
	printf 'SERVER_VERSION=1\nWEBSITE_VERSION=1\nSITE_ADDRESS=books.example.com\n' > .env
	echo "1 1" > running
	chmod +x backup.sh
}
update() { PATH="$work/bin:$PATH" sh update.sh "$@" > log 2>&1; }
saved() { echo $(sed -n 's/^[A-Z]*_VERSION=//p' .env); }

store
update 2 2
check "an update works" "0, runs 2 2, saved 2 2" "$?, runs $(cat running), saved $(saved)"
update 1 1
check "a rollback works" "0, runs 1 1, saved 1 1" "$?, runs $(cat running), saved $(saved)"
update bad 2
check "a server that does not start is taken back" "1, runs 1 1, saved 1 1" "$?, runs $(cat running), saved $(saved)"
update 2 blank
check "a website that shows nothing is taken back" "1, runs 1 1, saved 1 1" "$?, runs $(cat running), saved $(saved)"

store 1
update 2 2
check "without a backup, nothing changes" "1, runs 1 1, saved 1 1" "$?, runs $(cat running), saved $(saved)"

store
PATH="$work/bin:$PATH" sh update.sh slow 2 > log 2>&1 &
sleep 1
kill -9 $!
wait $! 2> /dev/null
check "after a lost connection, the version that worked is still known" "1 1" "$(saved)"
sleep 3
update bad 2
check "and the next update can go back to it" "1, runs 1 1, saved 1 1" "$?, runs $(cat running), saved $(saved)"

store
PATH="$work/bin:$PATH" sh update.sh slow 2 > log1 2>&1 &
sleep 1
update 3 3
check "a second update at the same time is refused" "1" "$?"
wait
check "and the first one finishes" "runs slow 2, saved slow 2" "runs $(cat running), saved $(saved)"

# The stand-in for SSH runs the command on this computer. CUT names the command at which the connection breaks.
cat > "$work/bin/ssh" <<'END'
#!/bin/sh
for command; do :; done
case "$command" in
ls*) [ "$CUT" = ls ] && exit 255 ;;
tar*) [ "$CUT" = photos ] && { sh -c "${command% photos.tar}"; exit 255; } ;;
*sha256sum*) [ "$CUT" = photos ] || [ "$CUT" = checksum ] && { sh -c "$command" | head -n 1; exit 255; } ;;
esac
exec sh -c "$command"
END
chmod +x "$work/bin/ssh"

computer() { # a server with one backup, and a computer with an older copy
	rm -rf "$work/server" "$work/computer"
	mkdir -p "$work/server/backups/2027-01-31-020000" "$work/server/backups/2027-02-01-020000.unfinished" \
		"$work/computer/oldbook-backups/2027-01-01-020000"
	echo database > "$work/server/backups/2027-01-31-020000/database.dump"
	echo photos > "$work/server/backups/2027-01-31-020000/photos.tar"
	cd "$work/computer" || exit 1
	touch -d '30 days ago' oldbook-backups/2027-01-01-020000
}
copy() { PATH="$work/bin:$PATH" CUT=${1:-} sh "$scripts/copy-backup.sh" you@server "$work/server" > log 2>&1; }
copies() { echo $(ls oldbook-backups); }

computer
copy
check "a complete copy replaces the old one" "0, 2027-01-31-020000" "$?, $(copies)"
check "and has both files" "database.dump photos.tar" "$(echo $(ls oldbook-backups/2027-01-31-020000))"
for cut in photos checksum; do
	computer
	copy $cut
	check "connection lost at: $cut. The copy is not accepted, and the old one stays" \
		"failed, 2027-01-01-020000 2027-01-31-020000.unfinished" "$([ $? != 0 ] && echo failed), $(copies)"
done
computer
copy ls
check "a lost connection is not called a missing backup" "failed, 0" \
	"$([ $? != 0 ] && echo failed), $(grep -c 'no backup' log)"
rm -r "$work/server/backups/2027-01-31-020000"
copy
check "a missing backup is named" "1, 1" "$?, $(grep -c 'no backup' log)"

exit $failed
