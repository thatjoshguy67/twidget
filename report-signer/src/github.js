import { createPrivateKey, sign } from "node:crypto";
import { readFileSync } from "node:fs";

const api = "https://api.github.com";
const encode = data => Buffer.from(JSON.stringify(data)).toString("base64url");
const headers = token => ({
  Accept: "application/vnd.github+json", "User-Agent": "Twidget-Reports",
  Authorization: "Bearer " + token, "Content-Type": "application/json",
});

export function target(environment) {
  if (environment === "staging")
    return { id: 1504834964, name: "thatjoshguy67/twidget-reports-staging", private: true };
  if (environment === "production")
    return { id: 1290937908, name: "thatjoshguy67/twidget", private: false };
  throw new Error("Unknown environment");
}

export function loadKey() {
  const key = createPrivateKey({ key: readFileSync("/data/app.encrypted.pem"),
    passphrase: process.env.REPORT_KEY_PASSWORD });
  if (key.asymmetricKeyType !== "rsa") throw new Error("Expected an RSA key");
  return key;
}

// Never sign caller-provided data. GitHub receives only a server-built JWT.
// The same App can have both repositories installed. Select one immutable ID.
export function github(env, { key = loadKey, request = fetch } = {}) {
  const repo = target(env.RAILWAY_ENVIRONMENT_NAME);
  const client = env.REPORT_APP_CLIENT_ID;
  const installation = env.REPORT_APP_INSTALLATION_ID;
  if (!client || !/^\d+$/.test(installation)) throw new Error("Missing GitHub App IDs");

  async function scopedRequest(access, action) {
    const now = Math.floor(Date.now() / 1000);
    const message = encode({ alg: "RS256", typ: "JWT" }) + "." + encode({ iss: client, iat: now - 60, exp: now + 300 });
    const jwt = message + "." + sign("RSA-SHA256", Buffer.from(message), key()).toString("base64url");
    const signal = AbortSignal.timeout(15000);
    const response = await request(api + "/app/installations/" + installation + "/access_tokens", {
      method: "POST", signal, redirect: "error", headers: headers(jwt),
      body: JSON.stringify({ repository_ids: [repo.id], permissions: { issues: access } }),
    });
    if (response.status !== 201) throw new Error("GitHub authorization failed " + response.status);
    const { token, permissions } = await response.json();
    if (!token) throw new Error("Missing token");
    try {
      if (permissions?.issues !== access || Object.keys(permissions).some(k => k !== "issues" && k !== "metadata"))
        throw new Error("Unexpected permissions");
      const options = { headers: headers(token), signal, redirect: "error" };
      const listed = await request(api + "/installation/repositories", options);
      if (!listed.ok) throw new Error("Cannot verify repository access " + listed.status);
      const { total_count, repositories } = await listed.json();
      const actual = repositories?.[0];
      if (total_count !== 1 || repositories?.length !== 1 || actual.id !== repo.id ||
          actual.full_name !== repo.name || actual.private !== repo.private)
        throw new Error("Unexpected repository scope");
      return await action(options);
    } finally {
      // A failed revocation must never make a successful issue creation retry.
      const revoked = await request(api + "/installation/token", {
        method: "DELETE", headers: headers(token), redirect: "error", signal: AbortSignal.timeout(5000),
      }).catch(() => null);
      if (revoked?.status !== 204) console.warn("GitHub token revocation failed");
    }
  }

  return {
    verify: () => scopedRequest("read", () => repo.name),
    async create(issue) {
      if (env.REPORT_PUBLISH_ENABLED !== "true") throw new Error("Publishing disabled");
      return scopedRequest("write", async options => {
        const result = await request(api + "/repos/" + repo.name + "/issues", {
          ...options, method: "POST", body: JSON.stringify(issue),
        });
        if (result.status !== 201) throw new Error("GitHub issue creation failed " + result.status);
        const { number } = await result.json();
        if (!Number.isSafeInteger(number) || number <= 0) throw new Error("Missing issue number");
        return number;
      });
    },
  };
}
