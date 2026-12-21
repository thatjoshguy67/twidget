import { day, hour, hash } from "./ledger.js";

const dailyBytes = 80 * 1024 * 1024;
const secret = /-----BEGIN [A-Z ]*PRIVATE KEY|\b(?:github_pat_|gh[pousr]_|lin_api_|sk-|AIza|AKIA)[\w-]{12,}|\b(?:password|passcode|secret|authorization|bearer|cookie|api[ _-]?key|(?:access|refresh)?[ _-]?token)\s*[:= ]\s*\S{4,}|[\w.+-]+@[\w.-]+\.\w+|(?:\d[ .()-]*){10,}/i;
const link = /https?:|www\.|\b[a-z0-9-]+\.(?:com|net|org|xyz|io|gg|dev|ru|app|co|me)\b|@\w|#\d+|[\u202a-\u202e\u2066-\u2069]/i;
export function classify({ title, body }) {
  const text = (title + "\n" + body).normalize("NFKC").replace(/[\u200b-\u200d\ufeff]/g, "");
  if (/\x00|(.)\1{99}/iu.test(text) || (text.match(/https?:\/\//gi)?.length || 0) >= 6) return "reject";
  if (secret.test(text)) return "sensitive";
  if (link.test(text)) return "suspicious";
  return null;
}

// Only share a receipt across installations when all public fields match and
// neither report includes an attachment. No private metadata is returned.
export function duplicateKey(report) {
  return "public:" + hash(JSON.stringify([report.area, report.title, report.body, report.frequency, report.diagnostics]));
}

export function pause(db, reason) {
  db.set("paused", reason, { EX: 100 * 365 * day });
}

// Keep admission and publication budgets independent. A delayed approval or
// retry cannot cause an unlimited burst of new issues after an outage.
export function admit(db, report, installation, ip, hasPublisher, reportEnvironment) {
  // Only the server's private staging environment gets extra room for repeated tests.
  const installationLimit = reportEnvironment === "staging" ? 10 : 3;
  const reason = classify(report);
  const bytes = report.files.reduce((n, f) => n + f.bytes.length, 0);
  const key = hash([report.area, report.title, report.body].join("\n").normalize("NFKC").toLowerCase().replace(/\s+/g, " "));
  return db.atomic(() => {
    const previous = db.get("result:" + report.id);
    if (previous) return { reference: previous };
    if (reason === "reject") return { error: 400 };
    const duplicate = !reason && !bytes && db.get(duplicateKey(report));
    if (duplicate) return { reference: duplicate };
    if (db.get("admitted:" + report.id)) return { retry: true };
    if (db.used("install:" + installation, day) >= installationLimit || db.used("ip:" + ip, hour) >= 5)
      return { error: 429 };
    if (db.used("intake", hour) >= 10 || db.used("intake", day) >= 50 ||
        db.used("files", day) + bytes > dailyBytes)
      return { error: 429, alert: "intake_limit" };
    db.charge("install:" + installation);
    db.charge("ip:" + ip);
    db.charge("intake");
    db.charge("files", bytes);
    if (db.used("intake", 60) >= 5 && !db.get("paused")) pause(db, "volume_spike");
    const paused = db.get("paused");
    const repeated = db.get("similar:" + key);
    const hold = reason || paused || (!hasPublisher && "private_intake") ||
      (report.mediaToken && "media_review") || (repeated && "similar");
    db.set("similar:" + key, "1", { EX: day });
    if (hold) {
      db.hold(report, hold);
      const reference = "REVIEW-" + parseInt(report.id.slice(0, 8), 16);
      db.set("result:" + report.id, reference, { EX: 7 * day });
      return { reference, alert: paused || "review_requested" };
    }
    // Persist private attachments before any issue is created. Keep the original
    // expiry on retries and approval, even if publication takes several days.
    if (bytes) db.hold(report, "delivery");
    db.set("admitted:" + report.id, "1", { EX: 7 * day });
    return {};
  });
}

export function reservePublication(db, id) {
  return db.atomic(() => {
    const receipt = "github:" + id;
    const number = db.get(receipt);
    if (number === "pending") throw new Error("Awaiting reconciliation");
    if (number) return number;
    if (db.get("paused") || db.used("published", hour) >= 10 || db.used("published", day) >= 50)
      throw new Error("Publication paused");
    db.charge("published");
    db.set(receipt, "pending", { EX: 7 * day });
  });
}
