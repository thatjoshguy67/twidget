import { createHash, randomBytes, createPublicKey, X509Certificate } from "node:crypto";
import express from "express";
import { AttestKitError, CachedRevocationList, verifyAndroidKeyAttestation, verifyDeviceSignature } from "@attestkit/verifier";
import roots from "./android-attestation-roots.json" with { type: "json" };
import { rateLimit, hash } from "./ledger.js";

// Public debug certificate, not a secret and not proof of a particular APK.
// The Android package and signer are trusted only on a locked, verified device.
const debugSigner = "56d6822f9c9aaac4bf6397912a1acf54c7155cee3ba5d4ac5ee554e7cc9789fb";
const revocations = new CachedRevocationList({ timeoutMs: 6000 });
const ticket = () => randomBytes(32).toString("base64url");
const validToken = s => typeof s === "string" && /^[A-Za-z0-9_-]{43}$/.test(s);
const denied = res => res.status(403).json({ error: "report_not_authorized" });
const grantKey = value => "twidget:report:grant:" + createHash("sha256").update(value).digest("hex");

export function reportPolicy(environment, releaseSigners) {
  if (environment === "staging")
    return { packageName: "com.tjg.twidget.debug", signingCertDigests: [debugSigner] };
  if (environment !== "production" || !releaseSigners) return null;
  const digests = releaseSigners.split(",").map(s => s.trim().toLowerCase().replaceAll(":", ""));
  if (digests.some(d => !/^[0-9a-f]{64}$/.test(d) || d === debugSigner)) return null;
  return { packageName: "com.tjg.twidget", signingCertDigests: digests };
}

function verifyReportKey(chain, challenge, revocationList, policy) {
  const certificateChain = chain.map(c => Buffer.from(c, "base64"));
  const certs = certificateChain.map(c => new X509Certificate(c));
  // In addition to checking every signature, require issuers to be CAs.
  if (certs[0].ca || certs.slice(1).some((issuer, i) => !issuer.ca || !certs[i].checkIssued(issuer)))
    throw new Error("invalid_issuer");
  const result = verifyAndroidKeyAttestation({
    certificateChain, challenge, trustedRoots: roots, revocationList,
    ...policy,
    allowedSecurityLevels: ["TrustedEnvironment", "StrongBox"],
    allowedBootStates: ["Verified"], requireLockedBootloader: true,
  });
  if (!result.appIdTrusted || result.packageNames.length !== 1 || result.signingCertDigests.length !== 1)
    throw new Error("unexpected_app");
  return result.publicKeyPem;
}

// Each token is random, short lived and atomically consumed by the service.
// Authorization records contain only digests, never certificates or private keys.
export function mountReportAuthorization(app, db, policy, {
  checkKey = verifyReportKey, status = revocations,
} = {}) {
  const challengeKey = value => "twidget:report:challenge:" + policy.packageName + ":" + value;
  const uploadKey = value => grantKey(value) + ":" + policy.packageName;
  const limit = name => rateLimit(db, name, 12);
  app.post("/problem-reports/challenge", limit("challenge"), async (_req, res) => {
    const challenge = ticket();
    try {
      if (db.set(challengeKey(challenge), "1", { NX: true, EX: 120 }) !== "OK")
        return res.sendStatus(503);
      res.json({ challenge });
    } catch { res.sendStatus(503); }
  });

  app.post("/problem-reports/authorize", limit("authorize"), express.json({ limit: "32kb", inflate: false }),
    async (req, res) => {
      const { challenge, digest, chain, signature, installation, installationSignature } = req.body ?? {};
      if (!validToken(challenge) || !validToken(digest) ||
          typeof installation !== "string" || !/^[A-Za-z0-9+/]{122}==$/.test(installation) ||
          typeof installationSignature !== "string" || !/^[A-Za-z0-9+/]{80,100}={0,2}$/.test(installationSignature) ||
          !Array.isArray(chain) || chain.length < 2 || chain.length > 8 ||
          !chain.every(c => typeof c === "string" && /^[A-Za-z0-9+/]{100,8192}={0,2}$/.test(c)) ||
          typeof signature !== "string" || !/^[A-Za-z0-9+/]{80,100}={0,2}$/.test(signature)) return denied(res);
      let list;
      try {
        if (db.getDel(challengeKey(challenge)) !== "1") return denied(res);
        list = await status.get();
      } catch { return res.sendStatus(503); }
      try {
        const publicKeyPem = checkKey(chain, Buffer.from(challenge, "base64url"), list, policy);
        const data = Buffer.from(["twidget-report-v2", challenge, digest, installation].join("\n"));
        const key = createPublicKey({ key: Buffer.from(installation, "base64"), type: "spki", format: "der" });
        if (key.export({ format: "der", type: "spki" }).toString("base64") !== installation) return denied(res);
        verifyDeviceSignature({ publicKeyPem: key.export({ format: "pem", type: "spki" }), data, signature: installationSignature });
        verifyDeviceSignature({ publicKeyPem, data, signature });
      } catch (error) {
        // Only fixed verifier codes. Never log certificate contents or client values.
        console.warn("Report authorization rejected", error instanceof AttestKitError ? error.code : "INVALID_PROOF");
        return denied(res);
      }
      const grant = ticket();
      try {
        if (db.set(uploadKey(grant), digest + ":" + hash(installation), { NX: true, EX: 120 }) !== "OK")
          return res.sendStatus(503);
        res.json({ grant });
      } catch { res.sendStatus(503); }
    }, (_error, _req, res, _next) => res.sendStatus(400));

  return async (req, res, next) => {
    const match = /^Bearer ([A-Za-z0-9_-]{43})$/.exec(req.get("Authorization") ?? "");
    if (!match) return denied(res);
    try {
      const [digest, installation] = (db.getDel(uploadKey(match[1])) || "").split(":");
      if (!installation) return denied(res);
      res.locals.installation = installation;
      if (!validToken(digest)) return denied(res);
      res.locals.reportDigest = digest;
    } catch { return res.sendStatus(503); }
    next();
  };
}

export function verifyReportBody(req, res, next) {
  if (!Buffer.isBuffer(req.body)) return denied(res);
  const digest = createHash("sha256").update(req.get("Content-Type") + "\n").update(req.body).digest("base64url");
  if (digest !== res.locals.reportDigest) return denied(res);
  next();
}
