# Subprocessor register & cross-border transfer assessment — UU PDP

- **Owner:** Security Officer · **Last reviewed:** 2026-11-30 · **Issue:** #187
- Agreement and transfer-basis columns are **(proposed — pending legal sign-off)**.

Subprocessors are the third parties that process personal data on the platform's behalf (UU PDP Art. 51 — a processor
engaging another processor needs the controller's authorisation and an equivalent agreement). The list is derived from
the code, deployment manifests and CI; it differs by deployment profile.

## Register

| Subprocessor | Role | Personal data reached | Region | Required? | Agreement (proposed — pending legal) | Transfer basis (proposed — pending legal) |
|--------------|------|-----------------------|--------|-----------|--------------------------------------|-------------------------------------------|
| **AWS** (ap-southeast-3, Jakarta) | Hosting, S3 documents, RDS PostgreSQL, KMS, Secrets Manager, optional GuardDuty malware scan | All platform data (P1–P5) | **Indonesia** | Yes (EKS path) | AWS DPA / GDPR addendum | In-country — no cross-border transfer |
| **VPS provider** (single-server, ADR-0012) | Compute + disk for the whole stack | All platform data | **Set by operator — must be Indonesia** | Yes (single-server path) | Provider DPA | In-country **if** an Indonesian region is chosen — verify at deploy |
| **Cloudflare R2** (optional object storage) | Document storage alternative to S3 | Due-diligence content | Set by bucket jurisdiction | Optional | Cloudflare DPA | Verify jurisdiction / transfer basis before use |
| **Sentry** | Error monitoring | Potentially account identity in stack traces (P6) | **(verify: EU/US SaaS unless self-hosted)** | Optional (`SENTRY_DSN`) | Sentry DPA | Needs a transfer basis **or** data scrubbing + region choice (see below) |
| **SMTP relay** | Transactional email delivery | Recipient email, display name (P4) | Set by chosen relay | Yes | Relay DPA | Verify relay region/transfer basis |
| **Microsoft Entra ID** | Optional SSO brokering for the firm's own staff | Staff identity (email, name) | Microsoft tenant region | Optional | Microsoft DPA | Firm's own staff only; verify tenant region |
| **Google** (Workspace) | Optional SSO brokering for the firm's own staff | Staff identity | Google region | Optional | Google DPA | Firm's own staff only; verify region |
| **Let's Encrypt** (ACME via Caddy, single-server) | TLS certificate issuance | None (domain validation only) | US non-profit (ISRG) | Yes (single-server) | N/A — no personal data | N/A |
| **ClamAV signature CDN** (`database.clamav.net`) | Malware signature downloads | None (outbound signature fetch only) | CDN | Optional (`--profile processing`) | N/A — no personal data | N/A |
| **GitHub** (GHCR, Actions) | Container registry & CI | None in production (build artifacts, source, synthetic test data only) | US (Microsoft) | Build/release only | GitHub DPA | No production personal data |

## Cross-border transfer assessment (UU PDP Art. 56)

Primary processing is **in Indonesia** (AWS `ap-southeast-3` per [ADR-0011](../adr/0011-lean-architecture-simplification.md);
single-server deployments must pick an Indonesian region — see [subprocessors register](#register)). The flows that may
leave Indonesia are the **optional** ones: Sentry, the SMTP relay, and SSO brokering for the firm's own staff.

For each outbound flow, UU PDP Art. 56 requires one of: an adequate level of protection in the receiving country, an
appropriate safeguard (e.g. the subprocessor's DPA / standard clauses), or the data subject's consent. **(proposed —
pending legal sign-off:** complete the basis per subprocessor above; if Sentry cannot stay in-country, enable PII
scrubbing (`beforeSend`) and send error metadata only, or self-host, so no due-diligence content leaves Indonesia_)._

## Decisions required

1. **Sentry:** choose region / self-host, and configure data scrubbing so no document content or special personal data
   is sent. Reflect the outcome in [retention.md](retention.md) P6 and in the backend Sentry config.
2. **SMTP relay & SSO brokers:** record each provider's region and transfer basis.
3. **PP No. 33/2026:** confirm applicability and effective date with Legal; update this register and the RoPA.
4. Keep this register updated in the same pull request as any change that adds or removes a subprocessor
   (CONTRIBUTING "Personal data (UU PDP)").
