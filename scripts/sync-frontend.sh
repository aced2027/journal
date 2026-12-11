#!/usr/bin/env bash
# Rebuild the React SPA (frontend/) and sync the exported static bundle
# into the Spring Boot server resources. Run from the project root:
#   bash scripts/sync-frontend.sh
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

cd "$ROOT/frontend"
if [ ! -d node_modules ]; then
  npm install --no-audit --no-fund --loglevel=error
fi
npm run build

rm -rf "$ROOT/src/main/resources/static"
mkdir -p "$ROOT/src/main/resources/static"
cp -r out/. "$ROOT/src/main/resources/static/"

echo "static bundle synced: $(find "$ROOT/src/main/resources/static" -type f | wc -l) files"
