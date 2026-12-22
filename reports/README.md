# Twidget feedback service

The Android client uses the same three routes on its first-party bridge for
both Play and direct downloads. The bridge streams the signed bytes to this
private service. This service verifies reports and stores attachments encrypted on Railway.
A separate private Railway service handles GitHub issue creation. It does not use Play Integrity.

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

Keep both publication switches off while configuring. Never put secrets in
Gradle, APKs, source control or logs.

1. [Register one GitHub App](https://github.com/settings/apps/new) named Twidget
   Reports. Disable webhooks and user authorization flows. Grant only repository
   **Issues** read and write and mandatory metadata read access. Install on
   `thatjoshguy67/twidget-reports-staging` (private) and
   `thatjoshguy67/twidget` (public) only. Create the labels `user-report` and
   `needs-triage`. Treat all bot-authored issue text as untrusted in automation.
2. [Provision the private Railway signer](../report-signer/README.md) in the
   target environment. Its private caller credential is the only GitHub-related
   secret that belongs on the reports service. Check connectivity with
   `node src/review.js signer` from the reports service shell.
3. In Linear's GitHub settings, connect both the public Twidget repository and
   the private staging repository to the existing That Josh Guy team. Use
   one-way issue creation from GitHub to Linear for each repository. Updates to
   linked issues sync both ways. Leave the team-wide outbound default unset.
   Native sync creates the team issue. For automatic assignment to Twidget,
   [configure the private project router](../project-router/README.md).
   Only that worker needs a dedicated Linear key. Confirm routing in Linear
   separately since a GitHub receipt confirms only GitHub creation.
4. Configure [operator alerts](#operator-alerts). Production requires email
   or a webhook. Staging can use service logs alone.
5. Production also requires `REPORT_RELEASE_SIGNERS_SHA256`, a comma-separated
   list of the official direct APK and Play **app signing** certificate SHA-256
   fingerprints. Obtain the former with `apksigner verify --print-certs` on the
   signed release and the latter from Play Console. Exclude the upload key unless
   it also signs a distributed APK. Debug signing is rejected.
6. When authorized, set `REPORT_PUBLISH_ENABLED=true` on the private staging
   signer first, then the staging reports service. Redeploy each one. Verify the sandbox destination, restricted bot,
   alerts and attachment handling with an approved synthetic submission.
   Configure production separately and enable the production proxy last.
   Existing held reports stay private until individually approved.

## Operator alerts

Choose one delivery method on the private `twidget-reports` service. Leave
the other method unset. Keep credentials out of the bridge and Android app.

For email, [verify a sending domain](https://resend.com/domains) in Resend
and create a [Sending access key](https://resend.com/api-keys) restricted to
that domain. Set the following service variables in the target environment.

| Variable | Value |
| --- | --- |
| `REPORT_RESEND_API_KEY` | Dedicated sending key. Seal it in Railway. |
| `REPORT_ALERT_FROM` | One plain address on the verified domain |
| `REPORT_ALERT_TO` | One plain operator inbox address |

Run this only to send a real setup email from a shell with those variables
and `RAILWAY_ENVIRONMENT_NAME` set. It works without starting intake or
enabling publication. Check the recipient's inbox to confirm delivery.

```sh
node --input-type=module -e 'import { testEmail } from "./src/alerts.js"; if (!await testEmail(process.env)) process.exitCode = 1'
```

Alternatively set `REPORT_ALERT_WEBHOOK` to a private HTTPS endpoint accepting
JSON with a `text` field. The webhook receives the environment and event name.

Alerts cover held reports, publication pauses, intake limits, unconfirmed
GitHub delivery and project assignment problems. Each event type triggers at
most once every 15 minutes. Email uses fixed instructions and excludes report
text, files, diagnostics and user identifiers. A timeout, network error, rate
limit or server error triggers one retry with the same Resend idempotency key.
Check the service logs for delivery failures. Submissions never wait for email.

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

Pause blocks new publication, manual approvals, project routing and public media downloads.
If the reports service is compromised, disable publishing on the independent signer as well.
A request already sent to GitHub can still finish. Resume never flushes the
queue. Check held text in a private terminal. Sensitive matches cannot be
approved. Reject those and request a sanitized submission where possible.
Use `node src/review.js file <id> <zero-based-index>` only with stdout redirected
to a protected file. Treat all attachments as hostile and never auto-extract
archives. Payloads use AES-256-GCM and expire seven days after intake. After
approval, reports without files are removed. Reports with files remain until
the original expiry and appear under their issue reference in the list.
Rejection removes the payload and disables its download immediately. It does
not delete an existing GitHub issue. Receipts prevent duplicate retries.

If a credential leaks, pause, [suspend the GitHub App installation](https://docs.github.com/en/apps/using-github-apps/reviewing-and-modifying-installed-github-apps),
revoke affected GitHub keys, rotate caller secrets and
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

Rolling limits apply to new reports. Each installation gets three per 24 hours
in production and ten in private staging. In both environments each IPv4
address or IPv6 /64 gets five per hour, and the service allows ten
per hour and fifty per day. Attachments share 80 MiB per day. Five new reports
in a minute pause publishing until an operator resumes it. Challenge, proof and
upload attempts each have a separate twelve-per-hour network limit.
Publications have independent hourly and daily caps, including approvals.
Repeated identical submissions reuse receipts. Identical public reports without
files can share a GitHub link. Similar reports, links, possible secrets and
contact details go to review. Screening is heuristic and cannot detect all PII.
Obvious spam is rejected. Only allowlisted diagnostics can appear inline.
Only public receipts use the GH prefix.

## Diagnostics and media

Release reports with **Send app logs** checked include a collapsible diagnostics
section in the issue body. The service renders the versioned, allowlisted
fields and never publishes raw log files. Reports without that field omit the
section. Debug reports, legacy uploads and manually attached bug reports have
no public file route.

A release user confirms public sharing by sending the signed `publicMedia`
part. The service files these reports immediately with a production bridge
download link unless another moderation rule holds them. Existing holds stay
private until reviewed. Inspect held media, including audio, notifications
and metadata, before approval. Reject unsafe content.
The signer receives a random identifier, never file bytes or a caller-supplied
URL. The bridge streams the original media as a download only after a successful
issue receipt. The link expires seven days after submission, even for delayed
approvals. Links allow 30 requests per network per hour and 500 downloads per
day across the service. No new GitHub permission is needed. The private
`media`, `logs` and `bug` file parts can never be promoted by approval.
