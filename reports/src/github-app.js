const encode = data => Buffer.from(JSON.stringify(data)).toString("base64url");
const api = "https://api.github.com";
const agent = { Accept: "application/vnd.github+json", "User-Agent": "Twidget-Reports" };

export function destination(environment) {
  if (environment === "staging") return "thatjoshguy67/twidget-reports-staging";
  if (environment === "production") return "thatjoshguy67/twidget";
  throw new Error("Unknown environment");
}

export function https(value) {
  const url = new URL(value);
  if (url.protocol !== "https:" || url.username || url.password) throw new Error("Invalid endpoint");
  return url;
}

// The worker receives a sign-only Vault token. GitHub's RSA private key never
// enters the process. Mint only for this repository and verify its visibility.
export function githubApp(env, request = fetch) {
  const { REPORT_APP_CLIENT_ID: client, REPORT_APP_INSTALLATION_ID: installation,
    REPORT_VAULT_SIGN_URL: endpoint, REPORT_VAULT_TOKEN: secret } = env;
  if (![client, installation, endpoint, secret].some(Boolean)) return null;
  if (!client || !secret || !/^\d+$/.test(installation)) throw new Error("Incomplete App configuration");
  const vault = https(endpoint);
  const repo = destination(env.RAILWAY_ENVIRONMENT_NAME);
  return async signal => {
    const now = Math.floor(Date.now() / 1000);
    const message = encode({ alg: "RS256", typ: "JWT" }) + "." + encode({ iss: client, iat: now - 60, exp: now + 300 });
    const signed = await request(vault, {
      method: "POST", signal, redirect: "error",
      headers: { "X-Vault-Token": secret, "Content-Type": "application/json" },
      body: JSON.stringify({ input: Buffer.from(message).toString("base64"), hash_algorithm: "sha2-256", signature_algorithm: "pkcs1v15" }),
    });
    if (!signed.ok) throw new Error("Signing unavailable");
    const signature = /^vault:v\d+:([\w+/]+=*)$/.exec((await signed.json()).data?.signature)?.[1];
    if (!signature) throw new Error("Signing failed");
    const jwt = message + "." + Buffer.from(signature, "base64").toString("base64url");
    const response = await request(api + "/app/installations/" + installation + "/access_tokens", {
      method: "POST", signal, redirect: "error",
      headers: { ...agent, Authorization: "Bearer " + jwt, "Content-Type": "application/json" },
      body: JSON.stringify({ repositories: [repo.split("/")[1]], permissions: { issues: "write" } }),
    });
    if (response.status !== 201) throw new Error("App authorization failed");
    const { token, permissions, repositories } = await response.json();
    if (!token || permissions?.issues !== "write" || repositories?.length !== 1 ||
        repositories[0].full_name !== repo || repositories[0].private !== (env.RAILWAY_ENVIRONMENT_NAME === "staging"))
      throw new Error("Unexpected App scope");
    return token;
  };
}
