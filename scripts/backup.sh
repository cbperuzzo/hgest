#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."

ENV_FILE="${ENV_FILE:-.env.prod}"
KEEP_DAYS="${KEEP_DAYS:-14}"
KEEP_REMOTE_DAYS="${KEEP_REMOTE_DAYS:-60}"

mkdir -p backups
file="hgest-$(date +%Y%m%d-%H%M%S).dump"
tmp="backups/.$file.tmp"
trap 'rm -f "$tmp"' EXIT

db() { docker compose -f docker-compose.prod.yaml --env-file "$ENV_FILE" exec -T db "$@"; }

db sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > "$tmp"
db pg_restore --list < "$tmp" > /dev/null
mv "$tmp" "backups/$file"
echo "$(date -Is) saved backups/$file ($(du -h "backups/$file" | cut -f1))"

find backups -maxdepth 1 -name 'hgest-*.dump' -mtime "+$KEEP_DAYS" -delete

if grep -qE '^HGEST_R2_BACKUP_BUCKET=.+' "$ENV_FILE"; then
  docker run --rm ${RCLONE_DOCKER_ARGS:-} --env-file "$ENV_FILE" -v "$PWD/backups:/backups:ro" \
    -e FILE="$file" -e KEEP="$KEEP_REMOTE_DAYS" --entrypoint sh rclone/rclone:1 -euc '
      export RCLONE_CONFIG_R2_TYPE=s3 RCLONE_CONFIG_R2_PROVIDER=Cloudflare RCLONE_CONFIG_R2_NO_CHECK_BUCKET=true
      export RCLONE_CONFIG_R2_ENDPOINT="$HGEST_R2_ENDPOINT"
      export RCLONE_CONFIG_R2_ACCESS_KEY_ID="$HGEST_R2_ACCESS_KEY_ID"
      export RCLONE_CONFIG_R2_SECRET_ACCESS_KEY="$HGEST_R2_SECRET_ACCESS_KEY"
      rclone copyto "/backups/$FILE" "r2:$HGEST_R2_BACKUP_BUCKET/db/$FILE"
      rclone delete "r2:$HGEST_R2_BACKUP_BUCKET/db" --include "hgest-*.dump" --min-age "${KEEP}d"
    '
  echo "$(date -Is) uploaded $file"
fi
