# Retention schedule — UU PDP Art. 44 (delete when the purpose ends)

- **Owner:** Security Officer · **Last reviewed:** 2026-11-30 · **Issue:** #189
- Periods marked **(proposed — pending legal sign-off)** need Legal/Security Officer confirmation.

UU PDP Art. 44 requires personal data to be deleted or anonymised when its purpose is met or the retention period
ends. This table sets a period per store and records how it is enforced.

| Store | Data | Retention | Enforcement | Status |
|-------|------|-----------|-------------|--------|
| Project / business data (`dr`, `fnd`, `req`, `qna`, `rpt`, project activity) | Due-diligence content, findings, Q&A, reports, time entries, comments | Default **365 days** after the project is archived; configurable per organization (`default_retention_days`) and per project (`retention_period_days`) | Automated purge job per project (ADM-06, `V15__project_retention_policy.sql`) | ✅ enforced |
| Document binaries | Uploaded files & renditions | With their project (above) | Object-store delete during purge | ✅ enforced |
| `adm.user_account` | Account identity | While the account exists | Disable, not delete, today; erasure/pseudonymisation tracked in **#188** | ⚠️ partial (no erasure yet) |
| Keycloak events | Login/admin events | **90 days** (`eventsExpiration` 7776000s) | Keycloak realm setting | ✅ enforced |
| `audit.audit_log` | Actor id, **IP**, user agent, action, object | **(proposed — pending legal sign-off: 1095 days / 3 years)** | **None today** — insert-only triggers block every DELETE/TRUNCATE (`V3__audit_log.sql`), so entries live indefinitely. A controlled, audited expiry (monthly partitions + a privileged drop of expired partitions) is **not yet implemented** (#189 code part) | ❌ not enforced |
| Webhook delivery log | Delivery payloads (may echo personal data) | **30 days** (`WEBHOOK_LOG_RETENTION=P30D`) and at project purge | Nightly cron on one replica (ShedLock); `#90` | ✅ enforced |
| Modulith event publications (`public.event_publication`) | Serialized event payloads | Completed → deleted at once; incomplete/FAILED kept for the retry job | `spring.modulith.events.completion-mode: delete` (#115, `V202611111200`) | ✅ enforced |
| Sentry events | Error context, possibly account identity in stack traces | **(proposed — pending legal sign-off: 90 days)** + PII scrubbing | Set Sentry project retention + `beforeSend` scrubbing; errors only (`sentry.traces-sample-rate=0.0`) | ⚠️ to configure ([subprocessors.md](subprocessors.md) decision 1) |
| CloudWatch logs (AWS EKS path) | VPC flow logs, EKS control-plane, Postgres logs | **365 days** (`log_retention_days`) | Terraform log-group retention | ✅ enforced (EKS path) |
| Container logs (single-server) | Application logs (no personal data by policy) | Bounded by Docker log rotation | `compose.prod.yaml` logging options; errors go to Sentry | ✅ enforced |
| Backups | Database + document storage | Single-server **14 days** (`BACKUP_RETENTION_DAYS`); AWS RDS PITR 14 days | `backup-postgres.sh` / RDS PITR | ✅ enforced |

> **No personal data in logs, Sentry or metrics labels** (CONTRIBUTING / SECURITY.md). The Sentry row is a safeguard
> for incidental identity in stack traces, not a licence to log personal data.

## Remaining work (#189, separate code PR)

1. **Audit-log expiry.** Partition `audit.audit_log` by month and add a privileged, itself-audited job that drops
   partitions older than the agreed period, without weakening the insert-only triggers for live data. This is the one
   store with no enforced retention today.
2. **Sentry retention + scrubbing.** Configure the Sentry project retention and `beforeSend` PII scrubbing, and record
   the region decision in [subprocessors.md](subprocessors.md).

## Decisions required

- Confirm the audit-log retention period (proposed 3 years) against UU PDP, AML/record-keeping and any client
  contractual minimums.
- Confirm the Sentry retention period (proposed 90 days).
