#!/usr/bin/env bash
# Encrypted PostgreSQL backup (AES-256, passphrase from .env). Keeps the last 14 files.
# Cron example: 17 3 * * * cd /opt/aman/deploy && ./backup.sh >> backup.log 2>&1
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a
: "${BACKUP_PASSPHRASE:?set BACKUP_PASSPHRASE in .env}"
mkdir -p backups
out="backups/aman-$(date -u +%Y%m%dT%H%M%SZ).sql.gz.enc"
docker compose exec -T db pg_dump -U aman -d aman --no-owner \
  | gzip -9 \
  | openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass env:BACKUP_PASSPHRASE -out "$out"
ls -1t backups/*.enc | tail -n +15 | xargs -r rm --
echo "backup written: $out"
