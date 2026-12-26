#!/usr/bin/env bash
# Runs in the backup container. "now" makes one copy; "nightly" makes one at 02:00 Vietnam time.
set -euo pipefail

copy() {
  local name work
  name="oldbook-$(date -u +%Y%m%d-%H%M%S)"
  work=$(mktemp -d)
  pg_dump --format=custom --file="$work/database.dump" oldbook
  tar -C / -cf "$work/photos.tar" photos
  # Appears under its final name only when complete.
  tar -C "$work" -cf "/backups/.$name.part" database.dump photos.tar
  mv "/backups/.$name.part" "/backups/$name.tar"
  rm -rf "$work"
  find /backups -maxdepth 1 -name 'oldbook-*.tar' -mmin +$((7 * 24 * 60)) -delete
  echo "Backup written: $name.tar"
}

if [ "${1:-now}" = now ]; then
  copy
  exit
fi
trap 'exit 0' TERM
while true; do
  now=$(date -u +%s)
  next=$(date -u -d '19:00' +%s) # 02:00 in Vietnam
  [ "$next" -gt "$now" ] || next=$((next + 86400))
  sleep $((next - now)) & wait $!
  copy || echo "BACKUP FAILED"
done
