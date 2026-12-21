import { randomUUID } from "node:crypto";
import { setTimeout as delay } from "node:timers/promises";

// Use only fixed operator messages. Report contents and tracker errors stay out of email.
const messages = {
  review_requested: ["A report needs review",
    "Check the held reports with node src/review.js list. Review them before they expire in seven days."],
  volume_spike: ["Publishing paused after a spike in reports",
    "Check recent activity and held reports before resuming publication."],
  manual_pause: ["A report arrived while publishing was paused",
    "Check the review queue. Resuming publication will leave held reports in the queue."],
  intake_limit: ["The report intake limit was reached",
    "Check recent traffic and attachment usage. New submissions may be rejected until the limit resets."],
  delivery_failed: ["GitHub delivery could not be confirmed",
    "Check GitHub and the signer before retrying. A duplicate issue could be created if the original request succeeded."],
  project_route_delayed: ["Project assignment is delayed",
    "Check GitHub sync and the project router. Assignment will retry automatically."],
  project_route_conflict: ["Project assignment needs review",
    "Check the linked issue, its team and its current project. Automatic assignment stopped to preserve existing work."],
  project_route_expired: ["Project assignment expired",
    "Check for synced issues still missing their Twidget project. Automatic assignment stopped after seven days."],
};

// Accept one plain address per setting, never display names or recipient lists.
const address = /^[A-Za-z0-9_+%'-]+(?:\.[A-Za-z0-9_+%'-]+)*@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+$/;

function emailSender(env, request, sleep) {
  const { REPORT_RESEND_API_KEY: key, REPORT_ALERT_FROM: from, REPORT_ALERT_TO: to,
    RAILWAY_ENVIRONMENT_NAME: environment } = env;
  if (!["production", "staging"].includes(environment) || !/^re_[A-Za-z0-9_-]{12,}$/.test(key) ||
      !address.test(from) || !address.test(to)) throw new Error("Invalid report email settings");

  return async (subject, message) => {
    const body = JSON.stringify({
      from: "Twidget Alerts <" + from + ">", to: [to],
      subject: "[Twidget " + environment + "] " + subject,
      text: subject + "\n\n" + message + "\n\nTwidget feedback service (" + environment + ")",
    });
    const headers = { Authorization: "Bearer " + key, "Content-Type": "application/json",
      "Idempotency-Key": randomUUID() };
    for (let attempt = 0; attempt < 2; attempt++) {
      if (attempt) await sleep(2000);
      const response = await request("https://api.resend.com/emails", {
        method: "POST", headers, body, redirect: "error", signal: AbortSignal.timeout(5000),
      }).catch(() => null);
      if (!response) continue;
      await response.body?.cancel();
      if (response.ok) return true;
      if (response.status !== 429 && response.status < 500) break;
    }
    return false;
  };
}

// Operator-only setup check. It works before the service or its publisher is enabled.
export function testEmail(env, request = fetch) {
  return emailSender(env, request, delay)("Email alert test",
    "This is a setup check for Twidget email alerts. No report was submitted and no action is needed.");
}

export function createAlerts(env, db, request = fetch, sleep = delay) {
  const environment = env.RAILWAY_ENVIRONMENT_NAME;
  const email = env.REPORT_RESEND_API_KEY || env.REPORT_ALERT_FROM || env.REPORT_ALERT_TO
    ? emailSender(env, request, sleep) : null;
  const hook = env.REPORT_ALERT_WEBHOOK && new URL(env.REPORT_ALERT_WEBHOOK);
  if (hook && (hook.protocol !== "https:" || hook.username || hook.password)) throw new Error("Invalid webhook");
  if (email && hook) throw new Error("Choose either email or webhook alerts");
  if (!email && !hook && environment === "production") throw new Error("Production requires report alerts");

  return async function alert(event) {
    if (!Object.hasOwn(messages, event)) return;
    try {
      if (!db.set("alert:" + event, "1", { EX: 900, NX: true })) return;
      const text = "Twidget feedback " + environment + " " + event;
      console.warn(text);
      if (email) {
        if (!await email(...messages[event])) console.error("Alert email delivery failed");
      } else if (hook) {
        const response = await request(hook, {
          method: "POST", redirect: "error", signal: AbortSignal.timeout(5000),
          headers: { "Content-Type": "application/json" }, body: JSON.stringify({ text }),
        });
        await response.body?.cancel();
        if (!response.ok) console.error("Alert webhook delivery failed");
      }
    } catch {
      console.error("Alert delivery failed");
    }
  };
}
