# Production-Readiness Review — Diligence Platform

**Date:** 2026-11-27 · **Branch:** `fix/single-server-audit-hardening` · **Scope:** whole repository, with emphasis
on the single-server Docker Compose deployment (ADR-0012), which is the default production target and the least-tested
path.

## Method

Five parallel audit agents each took one dimension and reported evidence-based findings (file:line, confidence):
Security & secrets, Infrastructure & deployment, Backend runtime, CI/CD & supply chain, Frontend & operational docs.
Findings below are consolidated and triaged. Each is **Fixed** (applied in this branch), **Deferred-in-repo** (a
concrete in-repo fix is ready but needs a build/test cycle this environment can't run — no Docker daemon, no JDK), or
**Ops/Process** (organisational or external action, not a code change). One finding was **dismissed** as a false alarm.

## Verdict

The application layer is strong (BFF sessions, JWT+audience validation, RLS policy design, audit-log immutability,
SSRF defenses, CSP, ingestion resource bounds, minimal network exposure). The gaps are concentrated in the **default
single-server mode** and in **enforcement** (not mechanism) on the CI/CD side.

After this branch's fixes, the two genuinely dangerous defaults are closed: malware scanning no longer fails open, and
container logs can no longer fill the disk. The remaining go-live blockers are mostly ops/process (branch protection,
image-signature enforcement, a tested restore) plus two defense-in-depth code changes that need a build cycle.

| Severity | Fixed | Deferred-in-repo | Ops/Process | Dismissed |
|----------|:-----:|:----------------:|:-----------:|:---------:|
| Critical | 2 | — | 1 | — |
| High | 4 | 2 | 4 | 1 |
| Medium | 5 | 4 | 4 | — |
| Low/Info | 4 | — | 5 | — |

> Counts above are the original audit snapshot. **Update 2026-12-10:** SEC-04, BE-05, INF-06, SEC-01 (app
> containers), `distributionSha256Sum` (CI-07), and CI-05 are **merged in `main`** (PR #309–#311). Also **Fixed** on
> `main`: CI-02, CI-04 (docs), SEC-03 (config), OPS-03, OPS-05 (documented), and OPS-07. CI-08 stays deferred — a
> Playwright CI workflow was prototyped but the full stack starves a 2-core runner, so it needs a larger runner (the
> `mvp-flow` retry-safety fix is merged; tracked in #312). So the live Deferred-in-repo set is effectively CI-08, the
> `verification-metadata.xml` half of CI-07, and SEC-01's stateful services. See the per-finding rows below.

## Findings & status

| ID | Title | Severity | Status |
|----|-------|----------|--------|
| BE-01 | Default prod stack shipped with antivirus fail-**open** (`CLAMAV_MODE=external`) | Critical | **Fixed** |
| OPS-01 / INF-02 | No restore procedure for the single-server stack | Critical | **Fixed** |
| CI-01 | No enforced merge gate; self-merge on `main` is "current practice" | Critical→High | Ops/Process |
| INF-01 | No log rotation in `compose.prod.yaml` → disk fill | High | **Fixed** |
| BE-02 | No DB `statement_timeout` / `idle_in_transaction_session_timeout` | High | **Fixed** |
| BE-03 | K8s readiness probe didn't gate on DB health | High | **Fixed** |
| FE-01 | No React error boundary (built-in error page breaks CSP) | High | **Fixed** |
| SEC-01 | compose app containers lack read-only rootfs / cap-drop | High | **Fixed** (#310): backend + frontend hardened; stateful/root services left as-is |
| SEC-04 | Single-server backend logged in as DB owner (RLS backstop missing) | Medium→High | **Fixed** (#309): dedicated non-owner `diligence_app` login role |
| CI-02 | Deploy not gated on commit CI status; no `cosign verify` | High | **Fixed**: commit check-run gate + keyless `cosign verify` in `deploy.yml` |
| CI-03 | Image signatures produced but never verified at admission (Kyverno opt-in) | High | Ops/Process |
| CI-04 | Single-server mode has no supply-chain pipeline | High | **Fixed**: `cosign verify` procedure added to `deployment-single-server.md` |
| OPS-02 | Secret-rotation runbook was AWS/ESO-only | High | **Fixed** (compose section added) |
| OPS-03 | Core runbooks use K8s/RDS/NGINX commands | High | **Fixed**: single-server sections added to all remaining runbooks |
| BE-04 | "compose backend has no healthcheck → stack won't start" | High | **Dismissed** (image HEALTHCHECK satisfies it) |
| SEC-02 / INF-03 | Prod images default to mutable `:main` tag | Medium | **Fixed** (`.env.prod.example` placeholder) |
| INF-04 | No CPU/pids limits | Medium | **Fixed** (`pids_limit`; CPU documented as tunable) |
| INF-05 | Prometheus `external_labels: environment: local` leaks into prod | Low | **Fixed** |
| CI-05 | Trivy scans the `:scan` build, not the pushed image; `ignore-unfixed` | Medium | **Won't-reorder (#311)**: scanning the loaded image gates *before* push; `:scan` is byte-identical to the pushed build |
| CI-06 | Trivy-ignored Guava CVE not time-boxed | Medium | **Fixed** (review date added) |
| CI-07 | No Gradle dependency verification / wrapper checksum | Medium | **Partially fixed** (#309): wrapper `distributionSha256Sum` added; `verification-metadata.xml` still deferred |
| CI-08 | Playwright e2e suite never runs in CI | Medium | **Deferred** (#312): workflow prototyped; full-stack e2e needs a larger CI runner (2-core starves the stack). `mvp-flow` retry-safety fix landed (#311) |
| BE-05 | No correlation/trace ID in structured logs | Medium | **Fixed** (#309): `RequestIdFilter` |
| OPS-04 | ingestion-queue runbook contradicts single-server model | Medium | **Fixed** |
| OPS-05 | Alert rules fire into nothing (no Alertmanager/Grafana in compose) | Medium | **Fixed** (documented): advisory rules in compose documented; active alerts via Sentry + uptime monitor |
| INF-06 | App base images tag-pinned, not digest-pinned | Low | **Fixed** (#309): digest-pinned |
| BE-06 | Webhook delivery retries permanent 4xx responses | Low | **Fixed** |
| FE-02 | HSTS downgraded at the Caddy edge (shorter max-age, no preload) | Low | **Fixed** |
| OPS-06 | `DB_POOL_SIZE` default wrong in slow-api runbook | Low | **Fixed** |
| SEC-06 | SECURITY.md infra baseline is K8s-only, read as universal | Low | **Fixed** (scoped) |
| SEC-03 | Keycloak prod redirect URIs set by a manual Admin Console step | Medium | **Fixed** (config): `DILIGENCE_WEB_BASE_URL` in `compose.prod.yaml` & K8s Keycloak overlays (check existing volumes) |
| SEC-05 | Local `.env` holds a production-shaped OIDC secret | Low | Ops/Process |
| SEC-07 | Realm `sslRequired: external` | Info | By design (no action) |
| OPS-07 | On-call path not discoverable from README | Low | **Fixed**: `README.md` links to `docs/runbooks/README.md` and the incident register |

## Fixed in this branch

- **BE-01 — AV fail-open → fail-closed.** `.env.prod.example` and the `compose.prod.yaml` default are now
  `CLAMAV_MODE=required`; uploads are refused until the operator chooses in-process ClamAV (`--profile processing`,
  8 GiB preset) or verified external scanning (`external`). Comments document both safe paths. **Behavior change:** a
  fresh deployment will reject uploads until scanning is configured — this is intentional (a confidential data room
  must not silently accept unscanned files).
- **OPS-01 / INF-02 — restore for single-server.** Added a backup+restore section to `backup-restore.md` (stop writes
  → recreate roles → `gunzip | psql` for both the app and Keycloak DBs → verify) and extended
  `backup-postgres.sh` to also capture cluster roles (`pg_dumpall --roles-only`), without which a fresh-host restore
  would be missing `diligence_app`. Added an explicit RPO note (daily dump ≠ the ≤1 h target).
- **INF-01 — log rotation.** `json-file` driver capped at `max-size: 10m`, `max-file: 5` on the shared `x-hardening`
  anchor (all services).
- **INF-04 — pids limit.** `pids_limit: ${PIDS_LIMIT:-2048}` on the anchor (fork-bomb / thread-leak cap). CPU limits
  left as a documented, opt-in tunable (hard caps risk throttling the lean box and need load testing).
- **BE-02 — DB timeouts.** Hikari `connection-init-sql` sets `statement_timeout` (30s) and
  `idle_in_transaction_session_timeout` (60s), both env-tunable. Flyway uses its own datasource, so migrations are
  unaffected; long jobs (search reindex, report render, bulk export) stay under the cap by processing in bounded
  batches rather than one long statement, and `DB_STATEMENT_TIMEOUT` can be raised if a legitimate statement is cancelled.
- **BE-03 — readiness gates on DB.** `management.endpoint.health.group.readiness.include: readinessState, db`.
  Liveness stays lifecycle-only; AV/sidecar health deliberately excluded from readiness.
- **BE-06 — webhook retries.** A 4xx (except 408/429) now breaks the retry loop immediately.
- **FE-01 — error boundaries.** Added `app/global-error.tsx` (self-contained, inline styles only — CSP-safe, no
  provider) and `app/(app)/error.tsx` (translated Ant Design `Result`, reports to Sentry). Added `errorTitle` /
  `errorRetry` i18n keys to **both** en and id. Validated: `typecheck`, `lint`, and 106 unit tests pass.
- **SEC-02/INF-03 — image pinning.** `.env.prod.example` ships a non-pullable `sha-REPLACE_WITH_RELEASED_COMMIT`
  placeholder so `:main` is never run by accident.
- **FE-02 — HSTS.** Caddy edge aligned to `max-age=63072000; includeSubDomains; preload`.
- **INF-05 — Prometheus label.** Removed the hardcoded `environment: local` from the shared config.
- **OPS-02/03/04/06 — runbooks.** Added single-server sections to `secret-rotation.md`, `ingestion-queue.md`,
  `slow-api.md` (also fixed the `DB_POOL_SIZE` default).
- **SEC-06 — docs accuracy.** SECURITY.md "Infrastructure baseline" now states it describes the Kubernetes deployment
  and summarizes the compose hardening level.
- **CI-06 — CVE time-box.** Added a 2026-12-31 review date to the Guava suppression.

All config/YAML changes were validated with `docker compose -f compose.prod.yaml --env-file .env.prod.example config`
(exit 0). Frontend changes pass typecheck + lint + tests. Backend changes could not be compiled here (no JDK) but are
localized and will be built by `backend.yml` CI.

## Deferred-in-repo (fix ready; needs a build/test cycle)

These are real fixes, withheld only because they can't be validated in this environment and the downside of shipping
them unverified (a broken migration or a container that won't boot) would be worse than documenting them precisely.

### SEC-01 — compose container hardening — DONE for app containers (#310, verified)
Implemented for `backend` and `frontend` exactly as below, and verified by rebuilding both images and booting them with
`--read-only --cap-drop ALL`: the backend runs Flyway (35 migrations) and reaches `Started DiligenceApplication`; the
frontend boots and serves `/api/health` (200) and `/` (307) with no read-only-filesystem errors. The stateful /
root-entrypoint services (postgres, redis, keycloak, caddy) are intentionally left as-is — they need specific
capabilities and writable data paths.

The app images already run this exact profile under Kubernetes (`readOnlyRootFilesystem`, `drop:[ALL]`, non-root
10001). Port it to compose for `backend` and `frontend`, using a **disk-backed** writable mount for the backend's
`/tmp` (it buffers up to `HTTP_MAX_CONCURRENT_UPLOADS × 100 MB`; a `tmpfs` there would consume the RAM budget):
```yaml
  backend:
    read_only: true
    cap_drop: [ALL]
    volumes:
      - backend-tmp:/tmp     # disk-backed named volume (not tmpfs) so upload buffering stays off the RAM budget
  frontend:
    read_only: true
    cap_drop: [ALL]
    tmpfs:
      - /app/.next/cache
# add `backend-tmp:` under top-level volumes:
```
Harden `postgres`/`redis`/`keycloak`/`caddy` **separately and after testing** — their entrypoints run as root and need
specific caps (CHOWN, SETUID, SETGID, DAC_OVERRIDE, FOWNER), so a blanket `cap_drop:[ALL]` will break them. Validate
with `docker compose up` on a staging host before merging.

### SEC-04 — RLS backstop for single-server — RESOLVED (#309)
Resolved with the **non-owner login role** (the "stronger alternative" below), **not** `FORCE ROW LEVEL SECURITY`. The
single server now mirrors the AWS/K8s model (#177): the backend's runtime credential is a dedicated non-owner,
non-superuser login role `diligence_app` (`APP_DB_USER`/`APP_DB_PASSWORD`, created on a fresh volume by
`infrastructure/docker/postgres/init-app-role.sh`), while Flyway keeps the owner credential
(`FLYWAY_USERNAME`/`FLYWAY_PASSWORD`). Because the runtime role owns nothing and is not a superuser, RLS always applies
to it — even on a path that skips `SET LOCAL ROLE`.

`FORCE ROW LEVEL SECURITY` was **deliberately rejected** (see [ADR-0004](adr/0004-row-level-security.md)): it would
subject the owner — and therefore the SECURITY DEFINER helper functions that read memberships as the owner
(`prj.has_project_role`, `fnd.recompute_risk_levels`, `qna.next_question_number`, …) — to the policies they implement,
causing recursion on `prj.project_member` and silently skipped rows in owner-run data migrations.

Verified 2026-12-10 against a throwaway `postgres:17` + the locally built backend image: `diligence_app` is
`login=t, super=f, bypassrls=f`; V1's `CREATE ROLE … NOLOGIN` does **not** clobber the login role; the backend boots
(Flyway migrates as owner, app connects as `diligence_app`); default-privilege grants reach migration-created tables;
and `diligence_app` is denied DDL. **Existing volumes** need a one-time
`ALTER ROLE diligence_app WITH LOGIN PASSWORD …` (see [deployment-single-server.md](deployment-single-server.md) §7).

### Other deferred-in-repo
- **CI-05** — *(resolved as won't-reorder, documented here)* Trivy already gates **before** the
  push (exit-code 1 stops a vulnerable image reaching GHCR); the `:scan` build and the pushed build come from the same
  buildx cache and single platform, so they are byte-identical — scanning the pushed digest afterwards would only
  publish-then-fail. `ignore-unfixed: true` is kept on purpose so CVEs with no released fix don't block releases.
- **CI-07** — *(partially done, #309)* `distributionSha256Sum` added to `gradle-wrapper.properties`; Gradle
  dependency verification (`verification-metadata.xml`) still deferred (generate with `./gradlew --write-verification-metadata`).
- **CI-08** — *(deferred to #312: needs a larger CI runner)* A Playwright-in-CI workflow was prototyped and run against a
  `--profile app` compose-up stack; it booted the stack, bootstrapped the users and seeded E2E-001, and surfaced a
  real, now-fixed test bug (the ordered `mvp-flow` was not retry-safe — it mutates state but globalSetup seeds once per
  run, so a retry replayed step 1 against released state; `mvp-flow.spec.ts` now re-seeds in `beforeAll`, which reruns
  on each serial-group retry). But the whole stack (Keycloak, backend, ClamAV ~1 GiB, Tika, Gotenberg) plus the
  Playwright browser starves a standard 2-core GitHub runner, so ingestion-dependent steps (upload, malware-scan →
  citable) and even light steps time out intermittently. Reliable green needs a larger runner (or a slimmer e2e
  profile). The retry-safety fix to `mvp-flow.spec.ts` is kept; the workflow is tracked as a follow-up.
- **BE-05** — *(done, #309)* `RequestIdFilter` reads/generates `X-Request-Id` (and parses `traceparent`),
  puts them in MDC (emitted by the ECS console format), and echoes `X-Request-Id` on the response.
- **INF-06** — *(done, #309)* `node:22-alpine` and `eclipse-temurin:21-{jdk,jre}-noble` base images are now
  digest-pinned (as the infra images already were).

## Ops / Process (not code)

1. **CI-01 (top risk)** — enable a branch-protection ruleset on `main`: required status checks (backend, frontend,
   CodeQL, Security), ≥1 non-author approval, dismiss-stale-approvals; replace the placeholder `CODEOWNERS` teams.
   Every other CI guarantee is advisory until this is on.
2. **CI-03** — enforce image provenance in Kubernetes before launch: apply the Kyverno policy
   (`kubectl apply -k infrastructure/kubernetes/policies`, verify the hardcoded repo subject matches). (`deploy.yml`
   now gates on commit CI check-runs and `cosign verify` for CI-02, and `deployment-single-server.md` documents the
   mandatory `cosign verify` step for CI-04.)
3. **SEC-03 (existing volumes)** — new imports in `compose.prod.yaml` and the Kubernetes Keycloak overlays receive
   `DILIGENCE_WEB_BASE_URL` automatically; for any already-imported realm volume, verify in Admin Console that HTTPS
   redirect URIs are set and `http://localhost:3000/*` is removed.
4. **SEC-05** — confirm the local `.env` `OIDC_CLIENT_SECRET` is a throwaway; rotate it if it came from any shared
   environment. (It is git-ignored and not in history — no committed leak.)
5. **README go-live gates** — external penetration test, UAT sign-off, UU PDP governance approvals
   (DPIA/RoPA/Subprocessors), and quarterly restore cadence (first single-server drill completed 2026-11-30).

## Dismissed

- **BE-04** — claimed the compose backend has no healthcheck so `frontend: service_healthy` can't be satisfied and the
  stack won't start. The backend **image** defines a `HEALTHCHECK` (`apps/backend/Dockerfile:30-31`), which Docker
  Compose uses to satisfy `service_healthy`. The stack starts correctly; no change needed.
