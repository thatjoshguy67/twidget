# Twidget feedback service

The Android client uses the same three routes on its first-party bridge for
both Play and direct downloads. The bridge streams the signed bytes to this
private service. Only the service can authorize uploads, store reports or
contact trackers. It does not use Play Integrity.

## Deploy private intake

1. Run `npm ci` and `npm test` here with Node 22.21.x. Tests use local HTTP
   servers, synthetic signatures and mocked trackers.
2. In each Railway environment use one private service named `twidget-reports`,
   with this directory as the source, a single replica and a separate persistent
   volume at `/data` (at least 1 GB). Use `npm start` on port 8080 with no public
   domain. The service trusts one bridge hop for network rate limiting.
3. Set a separate random 32-byte hex `REPORT_REVIEW_KEY` in each service's
   secret settings. Keep it stable across deployments. Losing or replacing it
   makes held reports unreadable. A first-time setup example from a linked project
   follows. Never rerun against an existing key.

   ```sh
   node -e "process.stdout.write(require('node:crypto').randomBytes(32).toString('hex'))" |
     railway variable set REPORT_REVIEW_KEY --stdin -e staging -s twidget-reports
   ```

4. Leave `REPORT_PUBLISH_ENABLED` unset. Staging accepts reports privately
   without any tracker credentials. Production fails closed until fully configured.
   Enable `REPORT_PROXY_ENABLED=true` on the matching bridge only after checking
   service health. Keep all tracker and review credentials off the bridge.
5. In Twidget Debug, run `ReportAuthorizationInstrumentedTest` with
   `verifyReportAuthorization=true` on a compatible physical device to check
   authorization without creating a report. Older clients must update.

## Configure publishing later

Use separate identities, installations, keys, teams and volumes per environment.
Leave the switch off while configuring. Never put these secrets in Gradle, APKs,
source control or public logs.

1. [Register a GitHub App](https://github.com/settings/apps/new) for the environment.
   Disable webhooks and user authorization flows. Grant only repository **Issues**
   read and write and GitHub's mandatory metadata read access. Install only on
   the intended repository. Staging requires private
   `thatjoshguy67/twidget-reports-staging`. Production requires public
   `thatjoshguy67/twidget`. Create the labels `user-report` and `needs-triage`.
   Set `REPORT_APP_CLIENT_ID` and `REPORT_APP_INSTALLATION_ID` on the reports service.
   Treat all bot-authored issue text as untrusted in automation.
2. Generate a GitHub App RSA key and [import it into Vault Transit](https://developer.hashicorp.com/vault/docs/secrets/transit#bring-your-own-key-byok)
   with export disabled. Securely remove the local copy after verifying import.
   Grant the service identity only `update` on `transit/sign/<key-name>`.
   Set `REPORT_VAULT_SIGN_URL` to the full HTTPS endpoint ending in
   `/v1/transit/sign/<key-name>` and `REPORT_VAULT_TOKEN` to the restricted
   credential. Arrange token renewal or rotation. The service asks Vault to sign
   a short-lived JWT and requests a [one-hour installation token](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-an-installation-access-token-for-a-github-app)
   scoped to one repository. It checks the returned name and visibility before use.
3. Connect GitHub's inbound issue sync to a dedicated Linear team for that
   environment. Use a separate integration account with access only to that team,
   with read, issue update, private file upload and attachment creation permissions.
   Create its Twidget project, Todo state and Bug label. Set `REPORT_LINEAR_API_KEY`,
   `REPORT_LINEAR_ACTOR_ID` (the API viewer UUID), `REPORT_LINEAR_TEAM_ID` and
   `REPORT_LINEAR_PROJECT_ID`. The service checks all three IDs and the exact
   GitHub issue URL before attaching private files. Do not enable an outbound
   team default that mirrors private reports to a public repository.
4. Set `REPORT_ALERT_WEBHOOK` to a private HTTPS endpoint accepting JSON with
   a `text` field. Required in production. Events contain only the environment
   and a fixed reason, throttled to one per reason every 15 minutes. Staging
   without a webhook writes warnings to service logs.
5. Production also requires `REPORT_RELEASE_SIGNERS_SHA256`, a comma-separated
   list of the official direct APK and Play **app signing** certificate SHA-256
   fingerprints. Obtain the former with `apksigner verify --print-certs` on the
   signed release and the latter from Play Console. Exclude the upload key unless
   it also signs a distributed APK. Debug signing is rejected.
6. When authorized, set `REPORT_PUBLISH_ENABLED=true` on the private staging
   service and redeploy. Verify the sandbox destination, restricted bot,
   alerts and attachment handling with an approved synthetic submission.
   Configure production separately and enable the production proxy last.
   Existing held reports stay private until individually approved.

## Review and emergency controls

Run commands inside the **reports service** using an authenticated Railway
shell, for example `railway ssh -e staging -s twidget-reports`. Confirm the
environment before acting. No moderation routes are exposed over HTTP.

```sh
node src/review.js status
node src/review.js pause
node src/review.js list
node src/review.js show <id>
node src/review.js reject <id>
node src/review.js resume
node src/review.js approve <id>
```

Pause immediately stops new issue creation, including manual approvals.
A request already sent to GitHub can still finish. Resume never flushes the
queue. Check held text in a private terminal. Sensitive matches cannot be
approved. Reject those and request a sanitized submission where possible.
Use `node src/review.js file <id> <zero-based-index>` only with stdout redirected
to a protected file. Treat all attachments as hostile and never auto-extract
archives. Held payloads use AES-256-GCM and expire after seven days. Approval
deletes the encrypted copy after successful delivery. Rejection removes it
immediately. Receipt hashes expire separately to prevent duplicate retries.

If a credential leaks, pause, [suspend the GitHub App installation](https://docs.github.com/en/apps/using-github-apps/reviewing-and-modifying-installed-github-apps),
revoke affected Vault and Linear credentials, rotate exposed signing keys and
inspect issue edits, comments, automation and private file access before resuming.
A stolen credential can bypass the service limits. Revoke obsolete personal
tokens at their issuers after migration. Never automatically replay an uncertain
GitHub write. Check the destination first.

## Request and retention policy

Each submission signs a fresh two-minute challenge, the exact multipart digest
and a feedback-only installation key. Both keys sign the same request. The
server checks hardware attestation, locked verified boot, app package and signer,
[Google's trusted roots](https://android.googleapis.com/attestation/root)
and current revocations. Review pinned roots on rotation. Single-use upload
grants expire in two minutes. The installation key resets on reinstall. The
shared debug signer cannot prove who built an APK.

Rolling limits apply to new reports. Each installation gets three per day,
each IPv4 address or IPv6 /64 gets five per hour, and the service allows ten
per hour and fifty per day. Attachments share 80 MiB per day. Five new reports
in a minute pause publishing until an operator resumes it. Challenge, proof and
upload attempts each have a separate twelve-per-hour network limit.
Publications have independent hourly and daily caps, including approvals.
Repeated identical submissions reuse receipts. Identical public reports without
files can share a GitHub link. Similar reports, links, possible secrets and
contact details go to review. Screening is heuristic and cannot detect all PII.
Obvious spam is rejected. Only allowlisted diagnostics can appear inline.
Files remain private. Only public receipts use the GH prefix.
