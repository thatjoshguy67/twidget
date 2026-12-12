#!/usr/bin/env bash
set -euo pipefail

# Clones a read-only logical snapshot of production Postgres into the isolated
# Railway staging Postgres instance over Railway SSH (no public DB URL needed).
TMP_DUMP="$(mktemp "${TMPDIR:-/tmp}/twidget-staging-sync.XXXXXX.dump")"
trap 'rm -f "$TMP_DUMP"' EXIT

echo "Dumping production Postgres snapshot..."
railway ssh --environment production --service Postgres -- \
  'pg_dump -Fc -Z 1 --no-owner --no-privileges "$DATABASE_URL"' > "$TMP_DUMP"

echo "Restoring snapshot into staging Postgres..."
railway ssh --environment staging --service Postgres -- \
  'pg_restore --clean --if-exists --no-owner --no-privileges -d "$DATABASE_URL"' < "$TMP_DUMP"

echo "Staging Postgres sync complete."
