# Data Protection Impact Assessment (DPIA) — UU PDP Art. 34

- **Owner:** Security Officer · **Last reviewed:** 2026-11-30 · **Issue:** #186 · **Status:** draft — **not yet approved**
- A DPIA is required because the platform processes **specific personal data** (UU PDP Art. 4(2) — financial, possibly
  health/biometric) at scale and on a large number of data subjects (UU PDP Art. 34(2)).

## 1. Description of the processing

The platform runs company due diligence end to end (data room, request lists, findings, Q&A, reports) for an operating
firm and its client/target counterparties. See the [RoPA](record-of-processing-activities.md) for purposes, data
categories, lawful bases and retention. Uploaded documents routinely contain personal data of the target's and
client's personnel (names, employment, remuneration, financial data, and potentially health or other special data),
processed on the client's instruction with the operator as processor.

## 2. Necessity and proportionality

- Access is scoped by project and workstream, deny-by-default, enforced in the application **and** in PostgreSQL
  row-level security (information barriers, SECURITY.md; cross-workstream exposure closed in #278).
- Minimisation: external parties see only what their role requires (target: own uploads/Q&A; client: released
  findings/reports); previews are watermarked images, downloads/prints are restricted per folder.
- Retention is bounded and mostly automated (see [retention.md](retention.md)).

## 3. Risks to data subjects and mitigations

| # | Risk | Likelihood / impact | Mitigation (evidence) | Residual |
|---|------|---------------------|-----------------------|----------|
| R1 | Cross-project / cross-workstream exposure of confidential personal data (IDOR) | Low / High | Per-project & per-workstream RLS, module access checks, `CrossProjectAccessIntegrationTest`; annotations/clauses bounded in DB (#278) | Low |
| R2 | Unauthorised account access | Low / High | MFA for every role, step-up with `amr=otp`, breached-password blacklist, brute-force lockout, per-project IP allow-list | Low |
| R3 | Malware / data exfiltration via uploads | Low / High | Mandatory ClamAV scan (fail-closed, `CLAMAV_MODE=required`), type allowlist, isolated processing, restricted egress | Low |
| R4 | Over-retention of personal data | **Medium** / Medium | Project purge (ADM-06), 30-day webhook logs, 90-day Keycloak events — **but** `audit.audit_log` has no enforced expiry yet (#189) | **Medium until #189** |
| R5 | Personal data leaving Indonesia via optional subprocessors (Sentry, SMTP, SSO) | Medium / Medium | Primary processing in-country (ADR-0011); transfer assessment in [subprocessors.md](subprocessors.md) — **Sentry scrubbing/region still to decide** | **Medium until #187 decisions** |
| R6 | No self-service data-subject rights (access/rectification/erasure) | Medium / Medium | Manual handling by the Security Officer today; automated workflow tracked in **#188** | **Medium until #188** |
| R7 | Personal data appearing in logs/metrics | Low / Medium | Policy: no personal data in logs/Sentry/metric labels; single-line JSON logs; Sentry errors-only + scrubbing (#187) | Low |

## 4. Outcome

**Not yet approvable for go-live.** The residual risks R4, R5 and R6 depend on work that is tracked but not complete:

- R4 → audit-log retention enforcement (#189 code part).
- R5 → Sentry region/scrubbing and the transfer-basis decisions (#187).
- R6 → the data-subject request workflow (#188).

## 5. Approval (to be completed)

| Role | Name | Decision | Date |
|------|------|----------|------|
| Security Officer | _(pending)_ | _(pending)_ | |
| Legal | _(pending)_ | _(pending)_ | |

On approval, record residual risks as tracked issues and link them here (acceptance criterion of #186).
