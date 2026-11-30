# Governance & personal-data compliance register (UU PDP No. 27/2022)

This directory is the compliance register that [SECURITY.md](../../SECURITY.md) refers to. It documents how the
Diligence Platform processes personal data under **UU No. 27/2022 (Pelindungan Data Pribadi, PDP)** and its
implementing regulation **PP No. 71/2019** / **PP No. 33/2026** (applicability and effective date under legal review).

> **Status of the values in these documents.** Structure and the facts drawn from the codebase are authoritative.
> Every value that only Legal or the Security Officer can finalise — lawful basis per purpose, exact retention
> periods, the DPO's identity, subprocessor agreement and transfer-basis status — is marked
> **(proposed — pending legal sign-off)**. Nothing here is a legal conclusion until that review is recorded.

## Roles

- **Controller / Pengendali Data Pribadi:** the client firm for each engagement's due-diligence content; the operating
  firm (platform operator) for its own user accounts. The platform operator is a **processor / Prosesor Data Pribadi**
  acting on documented instructions for engagement content.
- **Data Protection Officer (DPO) / Pejabat Pelindungan Data Pribadi:** _(proposed — pending legal sign-off:_ the
  Security Officer named in project governance; confirm whether UU PDP Art. 53 mandates a dedicated DPO for this
  processing_)._
- **Register owner:** Security Officer. Review at least annually and on any change that adds a data category, a
  purpose, a store, a retention period or a subprocessor (CONTRIBUTING "Personal data (UU PDP)").

## Documents

| Doc | Covers | Issue |
|-----|--------|-------|
| [record-of-processing-activities.md](record-of-processing-activities.md) | Purposes, data categories and subjects, lawful basis, recipients, retention (RoPA, UU PDP Art. 31) | #185 |
| [data-protection-impact-assessment.md](data-protection-impact-assessment.md) | Risk assessment for high-risk processing (DPIA, UU PDP Art. 34) | #186 |
| [subprocessors.md](subprocessors.md) | Subprocessor register, data categories, region, agreement status, cross-border transfer assessment | #187 |
| [retention.md](retention.md) | Retention schedule per store and how each is enforced | #189 |

## Related decisions

- Hosting and data residency: [ADR-0003](../adr/0003-hosting-and-data-residency.md),
  [ADR-0011](../adr/0011-lean-architecture-simplification.md) (AWS `ap-southeast-3` Jakarta at launch),
  [ADR-0012](../adr/0012-single-server-docker-compose-production.md) (single-server VPS option).
- Data-subject request workflow (export, rectification, erasure) in the product: tracked in **#188** (not yet built;
  today users can only be disabled).
