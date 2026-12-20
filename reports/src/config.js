import { Ledger } from "./ledger.js";
import { destination, githubApp, https } from "./github-app.js";

export function configure(env) {
  const reportEnvironment = env.RAILWAY_ENVIRONMENT_NAME;
  destination(reportEnvironment);
  if (env.RAILWAY_VOLUME_MOUNT_PATH !== "/data" || !/^[a-f0-9]{64}$/.test(env.REPORT_REVIEW_KEY || ""))
    throw new Error("Persistent storage and a dedicated review key are required");
  const db = new Ledger("/data/" + reportEnvironment + ".sqlite", Buffer.from(env.REPORT_REVIEW_KEY, "hex"));
  const hook = env.REPORT_ALERT_WEBHOOK && https(env.REPORT_ALERT_WEBHOOK);
  if (!hook && reportEnvironment === "production") throw new Error("Production requires an alert webhook");
  function alert(event) {
    if (!db.set("alert:" + event, "1", { EX: 900, NX: true })) return;
    const text = "Twidget feedback " + reportEnvironment + " " + event;
    console.warn(text);
    if (hook) void fetch(hook, {
      method: "POST", redirect: "error", signal: AbortSignal.timeout(5000),
      headers: { "Content-Type": "application/json" }, body: JSON.stringify({ text }),
    }).then(r => { if (!r.ok) console.error("Alert delivery failed"); })
      .catch(() => console.error("Alert delivery failed"));
  }
  const appToken = env.REPORT_PUBLISH_ENABLED === "true" ? githubApp(env) : null;
  if (env.REPORT_PUBLISH_ENABLED === "true" && !appToken) throw new Error("Missing App configuration");
  return { db, reportEnvironment, alert, request: fetch, appToken,
    key: env.REPORT_LINEAR_API_KEY, teamId: env.REPORT_LINEAR_TEAM_ID,
    actorId: env.REPORT_LINEAR_ACTOR_ID, projectId: env.REPORT_LINEAR_PROJECT_ID,
    releaseSigners: env.REPORT_RELEASE_SIGNERS_SHA256 };
}
