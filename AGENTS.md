# AGENTS.md

Guidance for AI coding agents working in this repository. Humans: see
[README.md](README.md), [ARCHITECTURE.md](ARCHITECTURE.md) and [CONTRIBUTING.md](CONTRIBUTING.md).

## What this is

Diligence Platform — a web platform for running company due diligence end to end (request lists, a
controlled data room, findings & risk register, Q&A, reporting) for a consulting team, the client
(buy-side) and the target (sell-side). The spec is the PRD; requirement IDs (`PRJ-01`, `DOC-04`,
`ADM-02`, …) in code and docs refer to it — see [docs/prd](docs/prd/README.md).

## Layout

```
apps/backend/     Spring Boot 4 modular monolith (Java 21, Gradle Kotlin DSL)
apps/frontend/    Next.js 16 / React 19 / TypeScript / Ant Design 6, BFF auth, next-intl (id/en)
database/         Flyway migrations (one schema per module, RLS policies) + local-only seeds
infrastructure/   docker (local & prod images), kubernetes (Kustomize overlays), terraform
tests/            e2e (Playwright), performance (k6), security (OWASP ZAP DAST)
docs/             prd, adr, api, guides, governance, runbooks, security, uat
compose.yaml      Local dev stack          compose.prod.yaml  Single-server prod (ADR-0012)
```

Backend modules (`apps/backend/src/main/java/com/inpartnerhub/diligence/`): `admin`, `audit`,
`dataroom`, `finding`, `ingestion`, `notification`, `project`, `qna`, `report`, `request`,
`search`, `security`, `shared`. Module boundaries are enforced by a Spring Modulith test — do not
reach across a module's internals; go through its public API.

## Build, run, test

Use the Makefile (`make help`). Key targets:

| Command | Does |
|---------|------|
| `make up` | Start local infra (Postgres, Redis, SeaweedFS, Tika, Gotenberg, ClamAV, Keycloak, Mailpit) |
| `make backend-run` | Run backend on host → http://localhost:8080 |
| `make frontend-install && make frontend-run` | Frontend → http://localhost:3000 |
| `make backend-test` | Backend unit + modularity tests |
| `make backend-it` | Backend integration tests (Testcontainers, **needs Docker**) |
| `make frontend-check` | Format check, lint, typecheck, unit tests, build |
| `make verify` | Everything CI runs without Docker (`backend-test` + `frontend-check`) |

**Always run `make verify` before proposing a change is done.** Run `make backend-it` as well when
the change touches persistence, migrations, messaging, security filters, or anything a Testcontainers
test covers. Never claim a check you did not actually run — report the exact commands and results.

Playwright e2e tests (`tests/e2e/`) run in CI via `.github/workflows/e2e.yml` against the slim
`compose.e2e.yaml` stack (embedded ingestion/PDF fallbacks); performance (`tests/performance/`, k6) remains manual
against a full stack with the seed fixture.

## Conventions

- **Branches**: one issue → one branch → one PR. `feat/<issue>-<desc>`, `fix/...`, `chore/...`,
  `docs/...` from `origin/main`.
- **Commits**: [Conventional Commits 1.0.0](https://www.conventionalcommits.org/en/v1.0.0/).
  `<type>(scope): <description> (#<issue>)`, imperative, lower-case, issue number at the end; cite the
  PRD requirement ID when there is one. Scope = a module name or an area (`frontend`, `database`,
  `infra`, `ops`, `ci`, `deps`, `e2e`, `performance`, `docs`). Split a change that is both a fix and a
  feature into two commits.
- Match the style, naming, comment density and idioms of the surrounding code.
- Keep changes focused and localized; prefer going through existing module APIs over new cross-module coupling.

## Security & data-handling (this is a confidential data room — treat it as such)

- **RLS everywhere**: tenancy/project isolation is enforced by PostgreSQL Row Level Security. The app
  switches to `diligence_app` per transaction (`SET LOCAL ROLE`). Do not bypass it or query as the owner.
- **Audit log is immutable** — append-only; never add update/delete paths to it.
- **Auth is BFF-based**: the frontend holds an encrypted session; the browser never sees tokens. JWTs
  are validated with audience checks. MFA (TOTP) is mandatory for every role.
- **Malware scanning fails closed** (`CLAMAV_MODE=required`): uploads are refused until scanning is
  configured. Do not reintroduce a fail-open default.
- Honor existing SSRF defenses, CSP, egress allow-lists, and upload resource bounds — don't loosen them.
- Never commit secrets. `.env` / `.env.prod` are git-ignored; edit the `*.example` templates instead.

## Before go-live (known open gates — don't claim "production ready" without these)

Tracked in [docs/production-readiness-review-report.md](docs/production-readiness-review-report.md):
branch protection on `main`, Kyverno admission policy enforcement (`infrastructure/kubernetes/policies`), plus
process/legal gates: external pentest (#66), UAT sign-off, and UU PDP governance approvals
(DPIA/RoPA/Subprocessors).

## Docs to consult

- Architecture decisions: [docs/adr/](docs/adr/) — read the relevant ADR before changing an
  architectural choice.
- Operations: [docs/runbooks/](docs/runbooks/). Security policy: [SECURITY.md](SECURITY.md).
- API guidelines & OpenAPI workflow: [docs/api/](docs/api/).
