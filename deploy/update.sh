#!/usr/bin/env bash
# Builds and starts the code that is checked out now, after a backup. See DEPLOY.md.
set -euo pipefail
cd "$(dirname "$0")"
if [ -n "$(docker compose ps -q db)" ]; then
  docker compose run --rm -T backup now
fi
docker compose up -d --build --wait --remove-orphans
docker image prune -f --filter label=com.docker.compose.project=oldbook >/dev/null
echo "Running: backend $(git rev-parse --short HEAD), web $(git -C ../../oldbook-fe rev-parse --short HEAD)"
