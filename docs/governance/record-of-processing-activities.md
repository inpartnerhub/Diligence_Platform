# Record of Processing Activities (RoPA) — UU PDP Art. 31

- **Owner:** Security Officer · **Last reviewed:** 2026-11-30 · **Issue:** #185
- Values marked **(proposed — pending legal sign-off)** need Legal/Security Officer confirmation.

Records the processing the platform carries out, the lawful basis per purpose, the categories of data and data
subjects, recipients, and retention. Lawful bases below use UU PDP Art. 20: **(a)** consent, **(b)** performance of a
contract, **(c)** legal obligation, **(d)** vital interests, **(e)** public task, **(f)** legitimate interests.

## Categories of personal data and where they live

| Category | Data | Store (evidence) | Subjects |
|----------|------|------------------|----------|
| Account identity | email, display name, global role, locale, status, MFA flag, last login, organization | `adm.user_account` (`database/migrations/postgresql/V2__adm_identity.sql`) | Platform users |
| Authentication | password hash, TOTP secret, sessions, login events (90-day expiry) | Keycloak realm `diligence` (`infrastructure/docker/keycloak/diligence-realm.json`, `eventsExpiration` 7776000s) | Platform users |
| Project membership & activity | project role, workstream, time entries (hours), finding and Q&A comments, notifications | `prj.*`, `fnd.finding_comment`, `qna.*`, `ntf.*` | Internal team, client, target, observers |
| Audit trail | actor user id, **IP address**, user agent, action, object, timestamp | `audit.audit_log` (`V3__audit_log.sql`) | All users |
| Due-diligence content | personal data inside uploaded documents — names, employment, remuneration, financial and possibly health/biometric data of the target's/client's personnel; findings and Q&A referencing them | `dr.*` document storage (S3/R2/local), full-text index in PostgreSQL | Third parties named in documents |
| Integration logs | webhook delivery payloads (may echo the above) | webhook delivery log (30-day retention) | As above |

Due-diligence content can include **specific personal data** under UU PDP Art. 4(2) (financial, health, etc.); this is
the main driver of the [DPIA](data-protection-impact-assessment.md).

## Processing activities

| # | Purpose | Lawful basis (proposed — pending legal sign-off) | Data categories | Recipients | Retention |
|---|---------|--------------------------------------------------|-----------------|------------|-----------|
| P1 | Run a due-diligence engagement (data room, findings, Q&A, reports) | (b) contract with the client; operator acts as **processor** on the client's instruction | Project activity, due-diligence content | Engagement members scoped by project/workstream RLS; client (released findings/reports); target (own uploads/Q&A) | Project retention, default **365 days** after archival, then automated purge (ADM-06) |
| P2 | Identity & access management, MFA, step-up | (b) contract; (c) security obligation (UU PDP Art. 35 "keamanan") | Account identity, authentication | Keycloak; optional SSO brokers (Entra ID/Google) for the firm's own staff | While the account exists; Keycloak login events 90 days |
| P3 | Security monitoring & audit trail | (c) legal/security obligation; (f) legitimate interest in integrity | Audit trail (incl. IP) | Operator security staff (Super Admin); export to reviewers | **(proposed — pending legal sign-off: 1095 days / 3 years)**, then controlled expiry (#189; not yet implemented) |
| P4 | Transactional notifications (invites, deadlines, releases) | (b) contract; (f) legitimate interest | Account identity (email, name) | SMTP relay subprocessor | Sent immediately; not stored beyond the notification record (purged with the project) |
| P5 | Outbound webhooks to client-configured systems (ADM-07) | (b) contract; (a) the client enabling the integration | Integration logs | Client-operated receiver (Super Admin configures) | Delivery logs **30 days** (`WEBHOOK_LOG_RETENTION=P30D`), purged with the project |
| P6 | Error monitoring | (f) legitimate interest in availability | Potentially account identity in stack traces | Sentry subprocessor | **(proposed — pending legal sign-off: 90 days)**; errors only, no tracing (`sentry.traces-sample-rate=0.0`) |

See [retention.md](retention.md) for how each period is enforced and [subprocessors.md](subprocessors.md) for the
recipients and cross-border transfer assessment.

## Data-subject rights (UU PDP Art. 5–13)

Access, rectification, erasure, restriction and objection are **not yet self-service**: today a user can only be
disabled, and content purges with its project. The audited export/rectification/erasure workflow across modules is
tracked in **#188**. Until then, requests are handled manually by the Security Officer and recorded in the audit log.

## Open items for legal review

1. Confirm the lawful basis per activity (P1–P6) and the controller/processor split per engagement.
2. Confirm retention periods marked proposed (P3 audit trail, P6 Sentry).
3. Confirm DPO obligation and identity (UU PDP Art. 53).
4. Confirm the data-processing agreement template with each client (operator as processor).
