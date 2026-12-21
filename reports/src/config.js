import { projectQueue } from "./project-queue.js";
import { Ledger } from "./ledger.js";
import { destination, issuePublisher } from "./github-app.js";
import { createAlerts } from "./alerts.js";

export function configure(env) {
  const reportEnvironment = env.RAILWAY_ENVIRONMENT_NAME;
  destination(reportEnvironment);
  if (env.RAILWAY_VOLUME_MOUNT_PATH !== "/data" || !/^[a-f0-9]{64}$/.test(env.REPORT_REVIEW_KEY || ""))
    throw new Error("Persistent storage and a dedicated review key are required");
  const db = new Ledger("/data/" + reportEnvironment + ".sqlite", Buffer.from(env.REPORT_REVIEW_KEY, "hex"));
  const alert = createAlerts(env, db);
  const createIssue = issuePublisher(env);
  return { db, reportEnvironment, alert, createIssue,
    projects: projectQueue(db, env.REPORT_ROUTER_KEY, alert),
    releaseSigners: env.REPORT_RELEASE_SIGNERS_SHA256 };
}
