# Twidget project assignment

Linear's native GitHub sync creates an issue in the That Josh Guy team. This
private Railway service sets the project of that issue to Twidget. It never
creates an issue or posts a comment. It leaves the status, priority, assignee
and labels alone.

## Configure each environment separately

1. Keep the [inbound repository connection](../reports/README.md) enabled.
   Verify the team and project UUIDs in the worker against the intended
   workspace before deployment. Staging looks up only the private staging
   repository and production only the public one.
2. Deploy this directory as a single private Railway service named
   `twidget-project-router` with Node 22.21.x and `npm start`. It listens on
   port 8080. Give it no public domain, TCP proxy, GitHub credentials or volume.
3. Create a dedicated Linear personal key for this environment. Limit it to the
   That Josh Guy team and Read and Create/update issues. Store it as
   `LINEAR_API_KEY` on the router alone. Seal it in Railway. Team access is
   broader than project access, so revoke it at Linear if compromised.
4. Generate 32 random bytes as lowercase hex. Put the hex string in
   `REPORT_ROUTER_KEY` on the reports service and the SHA-256 hex digest
   of the UTF-8 string without a newline in `REPORT_ROUTER_KEY_SHA256` on
   the router. Use secret inputs and distinct keys for each environment.
   Deploy the router first, then the reports service.
5. Run `npm test` here and in the reports service. After an authorized test,
   compare the Linear attachment URL with the exact GitHub issue and confirm
   the Twidget project. Check `node src/review.js status` on the reports
   service for the pending count. Removing the reports service's router
   key disables routing without disabling GitHub publication.

## Delivery and recovery

A successful publication, including a manual approval, queues only a GitHub
issue number in the existing reports database. The reports service checks
every five seconds and sends one number per request over the private network.
The worker builds the exact URL and requires one matching attachment on the
expected team and the user-report label before setting a missing project.
Already assigned issues succeed without edits. Conflicting projects or
ambiguous matches stop with a conflict alert for manual review.

Publication never waits for Linear. Missing mirrors and temporary failures
retry with backoff up to one hour for seven days. The reports service alerts
on errors, delays, conflicts and expiry. Unpausing resumes pending assignments.
An empty queue alone cannot prove delivery. Review alerts and confirm the
project on the linked Linear issue. For older reports, verify the original
GitHub URL before assigning an unprojected mirror manually.
