#!/bin/sh
# Applies all migration SQL files (idempotent: IF NOT EXISTS / if_not_exists).
# Connection comes from standard PG* env vars (PGHOST, PGUSER, PGPASSWORD, ...).
set -e

echo "Waiting for database at ${PGHOST}:${PGPORT:-5432}..."
until pg_isready >/dev/null 2>&1; do
  sleep 2
done

for f in /migrations/*.sql; do
  echo ">> Applying ${f}"
  psql -v ON_ERROR_STOP=1 -f "${f}"
done

echo "Migrations complete."
