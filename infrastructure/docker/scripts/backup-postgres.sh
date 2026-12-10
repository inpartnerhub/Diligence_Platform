#!/usr/bin/env bash
# Daily PostgreSQL backup for compose.prod.yaml (application DB + Keycloak DB).
# Example cron (02:00 UTC daily):
#   0 2 * * * /opt/diligence/infrastructure/docker/scripts/backup-postgres.sh >> /var/log/diligence-backup.log 2>&1
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$ROOT_DIR"

ENV_FILE="${ENV_FILE:-.env.prod}"
COMPOSE_FILE="${COMPOSE_FILE:-compose.prod.yaml}"
BACKUP_DIR="${BACKUP_DIR:-/var/backups/diligence}"

load_env_file() {
  local file="$1"
  local line key val
  while IFS= read -r line || [ -n "$line" ]; do
    line="${line%$'\r'}"
    [[ "$line" =~ ^[[:space:]]*(#|$) ]] && continue
    if [[ "$line" =~ ^[[:space:]]*(export[[:space:]]+)?([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
      key="${BASH_REMATCH[2]}"
      val="${BASH_REMATCH[3]}"
      if [[ ${#val} -ge 2 && "${val:0:1}" == '"' && "${val: -1}" == '"' ]]; then
        val="${val:1:${#val}-2}"
      elif [[ ${#val} -ge 2 && "${val:0:1}" == "'" && "${val: -1}" == "'" ]]; then
        val="${val:1:${#val}-2}"
      fi
      export "$key=$val"
    fi
  done < "$file"
}

if [ -f "$ENV_FILE" ]; then
  load_env_file "$ENV_FILE"
fi

RETENTION_DAYS="${BACKUP_RETENTION_DAYS:-14}"

mkdir -p "$BACKUP_DIR"
trap 'rm -f "${globals_tmp:-}" "${tmp:-}"' EXIT
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
POSTGRES_USER="${POSTGRES_USER:-diligence}"
POSTGRES_DB="${POSTGRES_DB:-diligence}"
KEYCLOAK_DB_NAME="${KEYCLOAK_DB_NAME:-keycloak}"

# Cluster-global roles (diligence_app, diligence, keycloak) are not part of per-database dumps. Capture them so a
# restore onto a fresh host can recreate the login/RLS roles before the data is loaded.
globals_out="$BACKUP_DIR/globals-${STAMP}.sql.gz"
globals_tmp="${globals_out}.tmp"
docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" exec -T postgres \
  pg_dumpall -U "$POSTGRES_USER" --roles-only | gzip -9 > "$globals_tmp"
mv "$globals_tmp" "$globals_out"
echo "Created backup: $globals_out"
if [ -n "${BACKUP_S3_URI:-}" ]; then
  aws s3 cp "$globals_out" "${BACKUP_S3_URI%/}/globals-${STAMP}.sql.gz"
fi

for db in "$POSTGRES_DB" "$KEYCLOAK_DB_NAME"; do
  out="$BACKUP_DIR/${db}-${STAMP}.sql.gz"
  tmp="${out}.tmp"
  # Keep ownership and privileges in the dump: the runtime role diligence_app owns no objects but holds the GRANTs and
  # ALTER DEFAULT PRIVILEGES that row-level security relies on. Dumping with --no-owner --no-privileges stripped them,
  # so a restored database refused every diligence_app query (verified by the restore drill, #68). The restore
  # recreates the cluster roles from the globals dump first, so the ownership/ACL references resolve.
  docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" exec -T postgres \
    pg_dump -U "$POSTGRES_USER" "$db" | gzip -9 > "$tmp"
  mv "$tmp" "$out"
  echo "Created backup: $out"
  if [ -n "${BACKUP_S3_URI:-}" ]; then
    aws s3 cp "$out" "${BACKUP_S3_URI%/}/${db}-${STAMP}.sql.gz"
  fi
done

find "$BACKUP_DIR" -type f -name '*.sql.gz' -mtime +"$RETENTION_DAYS" -delete
