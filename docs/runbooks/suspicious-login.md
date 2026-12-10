# Suspicious logins and access attempts

**Alerts:** `DiligenceLoginFailureSpike`, `DiligenceAccountLockouts`, `DiligenceProjectAccessBlocked`,
`DiligenceForbiddenSpike`, `DiligenceMassDownload`, `DiligenceRateLimitedUsers`. PRD Bab 7 (alerts for suspicious login attempts) and Bab 10.1 (anomalous login
detection, IP restriction per project).

## Check

1. **Keycloak events:** admin console → realm *diligence* → *Events* → filter `LOGIN_ERROR`. Group by IP address
   and username. Many users from one IP = password spraying; many IPs against one user = credential stuffing.
2. **Lockouts:** brute-force protection locks a user after 5 failures (realm settings). *Users → <user> →
   Brute force status*.
3. **Blocked project access:** audit log (`/admin/audit`) filter action `project.access-blocked` — shows the
   project, user and IP refused by the project's IP allow-list.
4. **Mass download:** audit log (`/admin/audit`) filter action `document.mass-download-detected` — user, project
   and number of documents within the window (`MASS_DOWNLOAD_ALERT_DOCUMENTS` in `MASS_DOWNLOAD_ALERT_WINDOW`,
   default 200 in 15 min). The user's `document.downloaded` / `document.bulk_downloaded` entries show what was taken.
   Bulk downloads of 50+ documents already required a fresh sign-in with MFA (step-up), so a stolen session alone
   cannot trigger this; a stolen password + second factor, or an insider, can.
5. **Rate-limited users:** application logs and NGINX Ingress logs for `429` by user. The backend allows each user 600
   requests per minute and 60 per minute for search, downloads and exports (`USER_RATE_LIMIT_*`); the ingress
   separately allows 600 per minute per IP (`limit-rpm`). A user hitting the limit from several IPs points at a shared
   or stolen account.
6. **403/404 spike:** audit and application logs by user — many different project or document IDs from one account
   suggests ID probing (IDOR). Row-level security blocks the data; the pattern is still a sign of a compromised or
   malicious account.

## Mitigate

- Block the source IP(s) at the NGINX Ingress / the load balancer (ingress `denylist-source-range` annotation or a
  security group rule) for spraying.
- Disable the targeted or suspicious account and sign out its sessions; ask the user to reset the password and
  re-enrol TOTP.
- For a blocked external user from a legitimate new location, the project manager adds that network to the
  project's IP allow-list after confirming with the client/target.
- Mass download that the user cannot explain: disable the account, sign out its sessions and treat it as a possible
  leak (SEV-1, [incident-response.md](incident-response.md)); the watermarks name the user on every page taken.
- If an account accessed documents it should not have: treat as SEV-1 ([incident-response.md](incident-response.md)).

> **Single-server (compose).** Reach the Keycloak Admin Console via SSH tunnel (`ssh -L 8180:127.0.0.1:8180 user@<vps>`),
> inspect `429`/access logs with `docker compose -f compose.prod.yaml logs backend caddy --since=30m`, and block
> abusive source IPs at the VPS host firewall (`ufw`/`nftables`) or cloud security group instead of NGINX Ingress
> annotations.
