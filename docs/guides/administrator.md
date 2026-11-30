# Guide for administrators

For the IT administrators (role **Super Admin**). Administration is under **Administration** in the menu. Your
account always uses two-factor authentication. Operational topics (deployments, backups, secrets) are in the
[runbooks](../runbooks/README.md), and security controls in [SECURITY.md](../../SECURITY.md).

## Roles

| Global role | Who | Notes |
|-------------|-----|-------|
| Super Admin | IT administrators | Administration and audit log. Never a project member by default. |
| Partner / Director | Engagement partners | Creates projects; releases findings; issues reports |
| Project Manager | Engagement managers | Creates projects; runs request list and Q&A |
| Analyst / Reviewer | Associates | Works in the projects they are added to |
| Client (buy-side) | Buyer's representatives | External: MFA and NDA |
| Target (sell-side) | Seller's representatives | External: MFA and NDA |
| Observer / Auditor | Internal or external auditors | Read-only; MFA and NDA |

The global role decides what a user may do in general. Access to a project comes from project membership, which
the project's partner or manager grants (**Team** tab), optionally per workstream and with an expiry.

## Organizations

**Administration → Organizations → New organization.** Choose the type:

- **Consultant**: the firm;
- **Client**: buy side;
- **Target**: sell side.

Projects link one client and one target organization, and external users can only join a project from those two.
Deactivate organizations that are no longer engaged. Deactivating one immediately ends the project access of its
client and target users (recorded in the audit log as `project.member-access-revoked`); they cannot be added to
projects while it is inactive. Reactivating it does not restore access: add the members again.

## Users

- **Invite user.** Enter the e-mail, name, organization, role and language.
  - The user receives an e-mail to set a password.
  - Every invited user also sets up two-factor authentication (TOTP).
  - External roles accept the NDA.
  - The user shows as **Invited** until their first sign-in, then **Active**.
- **Change role.** This takes effect within a few minutes, when the user's session next refreshes.
- **Disable.** The user is signed out at once: their Keycloak sessions end and the API refuses every further request,
  even with a token issued before (#173). Prefer it to deletion: the audit trail keeps
  their name. **Enable** restores access.
- Internal users who sign in through the company's Microsoft or Google account (SSO) are created automatically at
  their first sign-in, **without a role** ("No role yet"). They cannot use the platform until you assign one; until
  then they see a "No access yet" page after signing in.
- A user who lost their phone: reset the authenticator in Keycloak (realm *diligence* → Users → Credentials) after
  verifying their identity out of band.

## Personal data requests (UU PDP)

When a person exercises their rights under UU PDP No. 27/2022, a Super Admin handles it from the user's record. Both
actions need a recent sign-in with two-factor authentication (step-up) and are written to the audit log
(`pdp.data-exported`, `pdp.data-erased`).

- **Export** (right of access, `GET /api/v1/admin/users/{id}/personal-data`): returns, as JSON, every piece of
  personal data the platform holds about the user — their account and invitations, in-app notifications, recorded time
  entries, authored document annotations and their entries in the audit trail. Hand the file to the requester.
- **Erasure / rectification** (`POST /api/v1/admin/users/{id}/erasure`): deletes the identity in Keycloak and
  pseudonymises the account (the e-mail becomes `erased-<id>@erased.invalid`, the name becomes *Erased user*, the
  account is disabled), deletes notifications, and scrubs the author name on their annotations. The response reports
  how many records each module changed.
- **What is kept.** Records held under a legal basis are retained and now point to the pseudonymised user: billing
  **time entries**, and the **audit log** (immutable; it ages out on its own retention). Confirm with Legal before
  promising full deletion.

See the compliance register under `docs/governance/` for the processing and retention details.

## Groups

**Groups** collect users, for example a client's deal team or an internal practice group. **Edit members** to change
who belongs.

In the data room, the folder **Access** dialog grants to the whole target side or to individual users. Grants per
group are supported by the API but not yet offered in that dialog.

## Project templates

**Project templates** define what a new project starts with. Duplicate the standard template to adapt it, rather
than editing it.

| Field | Format |
|-------|--------|
| Data room folders | One folder per line |
| Request list items | One per line: `WORKSTREAM \| category \| description` |
| Finding categories | One per line: `WORKSTREAM \| category` |

Workstreams are `FINANCIAL`, `TAX`, `LEGAL`, `COMMERCIAL`, `OPERATIONAL`, `HR`, `IT_CYBER` and `ESG_COMPLIANCE`.
A line that does not follow the format is reported by its number.

## Risk matrix

**Risk matrix** sets the score thresholds (impact × likelihood, 1–25) for **Medium**, **High** and **Critical**.
They must increase.

**Save thresholds** re-rates every open finding and reports how many changed. Released findings keep the level they
were released with. Agree changes with the partners first: they affect ratings in all projects.

## Finding library

**Administration → Finding library** (or from the finding register's import drawer) maintains reusable standard
findings (`FND-06`) that analysts and managers can import into a project. Only Super Admins may create, edit or
deactivate library entries.

## Search index

**Administration → Search index** (`/admin/search`) lets a Super Admin trigger a full re-index of all `CLEAN`
documents into PostgreSQL full-text search (`dr.document_search_index`), view the current run progress and see the
latest completed run. Starting a re-index requires a recent MFA sign-in (step-up authentication).

## Webhooks

**Administration → Webhooks** (`/admin/webhooks`, `ADM-07`) registers outbound HTTPS webhook subscriptions for
integration events:

- Targets must use public HTTPS endpoints (private/loopback/link-local addresses are blocked to prevent SSRF).
- Signing secrets are encrypted at rest and displayed once on creation/rotation.
- Managing subscriptions requires a recent MFA sign-in (step-up authentication). Delivery logs are automatically
  purged after the retention period (`30` days by default) and on project purge.

## Audit log

**Audit log** lists every security-relevant action: who, when, from which IP address, on what, and the outcome.
This includes:

- sign-ins;
- document views and downloads;
- releases and issues;
- exports;
- membership and role changes.

Filter by action or object type. The log cannot be changed or deleted, not even by administrators.

Typical checks:

- who downloaded a document: filter by `document.downloaded`;
- what a user did before being disabled;
- a periodic review of external access.

## Checklist for a new engagement

1. The client and target organizations exist.
2. The partner, project managers and analysts have accounts with the right global roles.
3. External users are invited by the project manager's request, with their organization set.
4. After the engagement, the project is archived. External access ends automatically, and accounts no longer needed
   are disabled.
