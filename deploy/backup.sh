#!/usr/bin/env bash
# Sichert Datenbank und Uploads nach ./backups (14 Tage aufbewahrt).
# Als Cronjob, z. B. täglich 3 Uhr:
#   0 3 * * * cd /opt/hamstern/deploy && ./backup.sh >> backups/backup.log 2>&1
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p backups
stamp=$(date +%Y-%m-%d_%H%M)
docker compose exec -T db pg_dump -U hamstern -Fc hamstern > "backups/db_$stamp.dump"
docker compose exec -T server tar -cz -C /data . > "backups/uploads_$stamp.tar.gz"
find backups -name 'db_*.dump' -mtime +14 -delete
find backups -name 'uploads_*.tar.gz' -mtime +14 -delete
echo "$(date -Is) Backup ok: $stamp"
