# Twidget Reports signing service

Run one private `twidget-report-signer` instance in each Railway environment
that needs to publish. The single GitHub App is installed on both repositories.
The [private network](https://docs.railway.com/networking/private-networking)
is local to the environment. No public domain or TCP proxy is needed.

The signer accepts authenticated status checks and one fixed issue-creation
operation. It chooses the repository by Railway environment, requests an
installation token for the pinned repository ID, checks the permissions, scope,
name and visibility, and revokes the token after use. GitHub credentials stay
inside this service. It exposes no signing, token or issue editing endpoint.
The signer enforces its own limits of ten attempts per hour and fifty per day.
Production accepts an optional media identifier for the fixed bridge download
link. Staging rejects it. The signer never receives attachments. It retains
only request digests, timestamps and issue numbers for seven days.
An ambiguous issue write remains pending to avoid duplicate publication.

## Provision an environment

1. Deploy this directory with Node 22.21.x, one replica and a dedicated
   persistent volume mounted at `/data`. Keep `REPORT_PUBLISH_ENABLED=false`.
   Set `REPORT_APP_CLIENT_ID` and `REPORT_APP_INSTALLATION_ID` on the signer.
   Use separate service credentials, volumes and App keys for each environment.
2. Generate a fresh random 32-byte lowercase hex string as `REPORT_SIGNER_KEY`
   on **twidget-reports**. On **twidget-report-signer** set
   `REPORT_REQUEST_KEY_SHA256` to the SHA-256 hex digest of that string's
   UTF-8 bytes, without a newline. Send values over stdin. Never print them.
3. Generate a separate random 32-byte hex password as `REPORT_KEY_PASSWORD`
   on the signer alone. Encrypt the downloaded GitHub RSA key **locally** as
   PKCS#8 PEM using AES-256-CBC and that password. Upload only the encrypted
   file to `/data/app.encrypted.pem` on the signer volume, never to the build
   directory. Use private file permissions. [Seal the password in Railway](https://docs.railway.com/variables#sealed-variables)
   and restrict who can manage the service, access its shell or deploy builds.
4. From the signer shell run `node src/verify.js`. This requests read-only
   access, checks the repository and revokes the temporary token without
   creating an issue. From the matching reports service run
   `node src/review.js signer` to confirm the authenticated connection.
5. Follow the [reports setup](../reports/README.md) for issue sync,
   rollout and emergency controls. The signer and reports service each require
   their own explicit publication switch. Never automatically enable production.

A compromise of the signer or access to both the password and volume can
expose the GitHub App private key. Every key for the same App can authorize
both repositories. Separate keys allow independent rotation and revocation,
but GitHub does not restrict the App key itself to one repository. If exposed,
suspend the installation and revoke the affected key in GitHub. Rotate the
Railway password and the caller credential before resuming.
