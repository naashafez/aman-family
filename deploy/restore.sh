#!/usr/bin/env bash
# Restore an encrypted backup made by backup.sh:  ./restore.sh backups/aman-....sql.gz.enc
# WARNING: replaces the current database contents.
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a
file="${1:?usage: ./restore.sh <backup file>}"
read -r -p "This replaces all current data. Type RESTORE to continue: " ok
[ "$ok" = "RESTORE" ] || { echo "cancelled"; exit 1; }
docker compose stop api
docker compose exec -T db psql -U aman -d postgres -c "DROP DATABASE IF EXISTS aman WITH (FORCE);" -c "CREATE DATABASE aman OWNER aman;"
openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass env:BACKUP_PASSPHRASE -in "$file" \
  | gunzip | docker compose exec -T db psql -U aman -d aman -q
docker compose start api
echo "restored from $file"
