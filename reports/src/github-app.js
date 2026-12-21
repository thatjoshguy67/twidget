const signer = "http://twidget-report-signer.railway.internal:8080";

export function destination(environment) {
  if (environment === "staging") return "thatjoshguy67/twidget-reports-staging";
  if (environment === "production") return "thatjoshguy67/twidget";
  throw new Error("Unknown environment");
}

function headers(env) {
  if (!/^[a-f0-9]{64}$/.test(env.REPORT_SIGNER_KEY)) throw new Error("Invalid signer configuration");
  return { Authorization: "Bearer " + env.REPORT_SIGNER_KEY, "Content-Type": "application/json" };
}

export async function signerStatus(env, request = fetch) {
  const result = await request(signer + "/status", {
    headers: headers(env), signal: AbortSignal.timeout(5000), redirect: "error",
  });
  if (!result.ok) throw new Error("Cannot reach signer");
  const status = await result.json();
  if (status.repo !== destination(env.RAILWAY_ENVIRONMENT_NAME)) throw new Error("Wrong signer environment");
  return status.enabled === true;
}

// Pass only public fields to a fixed private endpoint. No credentials for
// GitHub, private attachments or environment selectors cross this boundary.
export function issuePublisher(env, request = fetch) {
  if (env.REPORT_PUBLISH_ENABLED !== "true") return null;
  const auth = headers(env);
  return ({ id, title, body, area, frequency, diagnostics, mediaToken }, signal) =>
    request(signer + "/issues", {
      method: "POST", signal, redirect: "error", headers: auth,
      body: JSON.stringify({ id, title, body, area, frequency, diagnostics, mediaToken }),
    });
}
