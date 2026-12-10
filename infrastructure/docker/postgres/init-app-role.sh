#!/bin/sh
# Runs once on fresh PostgreSQL initialization to create the application's runtime login role (SEC-04).
# The backend connects as this non-owner, non-superuser role, so PostgreSQL row-level security (ADR-0004) always
# applies to it — even on a code path that forgets to SET LOCAL ROLE — because only a superuser or a table owner
# can bypass RLS. Flyway keeps connecting as the schema owner (POSTGRES_USER) to create and alter objects; this role
# only ever reads and writes rows. It matches the AWS model where DB_USERNAME is diligence_app and FLYWAY_USERNAME is
# the owner (infrastructure/kubernetes/base/backend/external-secret.yaml).
#
# Fresh volumes only: an existing deployment keeps its role, so grant login once by hand (see
# docs/deployment-single-server.md):
#   ALTER ROLE diligence_app WITH LOGIN PASSWORD '<APP_DB_PASSWORD>';
set -eu

APP_USER="${APP_DB_USER:-diligence_app}"
APP_PASS="${APP_DB_PASSWORD:?APP_DB_PASSWORD must be set}"

psql -v ON_ERROR_STOP=1 \
  --username "$POSTGRES_USER" \
  --dbname "$POSTGRES_DB" \
  -v app_user="$APP_USER" \
  -v app_pass="$APP_PASS" <<'SQL'
-- Create the role if it does not exist yet; Flyway's V1 baseline then finds it present (its IF NOT EXISTS guard
-- skips creation) and grants it the schema privileges it needs.
SELECT format('CREATE ROLE %I WITH LOGIN PASSWORD %L', :'app_user', :'app_pass')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'app_user')
\gexec

-- Make sure it can log in with this password even if some earlier run created it as NOLOGIN.
SELECT format('ALTER ROLE %I WITH LOGIN PASSWORD %L', :'app_user', :'app_pass')
\gexec
SQL
