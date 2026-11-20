#!/bin/sh
# Daily database backup. Keeps 14 days. Run from cron, e.g.:
#   15 3 * * * /opt/engiloop/backend/server/deploy/backup.sh docker >> /var/log/engiloop-backup.log 2>&1
# Mode "docker" dumps from the compose db container; "host" uses the local PostgreSQL.
set -eu
MODE="${1:-docker}"
DIR="${BACKUP_DIR:-/var/backups/engiloop}"
mkdir -p "$DIR"
FILE="$DIR/engiloop-$(date +%Y%m%d-%H%M%S).sql.gz"
cd "$(dirname "$0")/.."
if [ "$MODE" = docker ]; then
  docker compose exec -T db pg_dump -U engiloop -d engiloop | gzip > "$FILE"
else
  sudo -u postgres pg_dump -d engiloop | gzip > "$FILE"
fi
find "$DIR" -name 'engiloop-*.sql.gz' -mtime +14 -delete
echo "$(date -Is) backup written: $FILE"
