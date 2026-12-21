import { createHash, timingSafeEqual } from "node:crypto";
import { createServer } from "node:http";
import { github, target } from "./github.js";

const hash = input => createHash("sha256").update(input).digest();
const fields = ["id", "title", "body", "area", "frequency", "diagnostics"];
const areas = ["AI", "UI", "Widgets", "Dashboard", "Data Sources", "Bridge", "Accounts", "Other"];
const literal = text => text.replaceAll("@", "＠").replaceAll("#", "＃").replaceAll("`", "ˋ");

function issue(data, repo) {
  const hasMedia = data && Object.hasOwn(data, "mediaToken");
  if (hasMedia && (repo.private || typeof data.mediaToken !== "string" || !/^[a-zA-Z0-9_-]{43}$/.test(data.mediaToken)))
    return null;
  if (!data || Object.keys(data).length !== fields.length + Number(hasMedia) || fields.some(k => typeof data[k] !== "string"))
    return null;
  const { id, title, body, area, frequency, diagnostics } = data;
  if (!/^[a-f0-9-]{36}$/.test(id) || !title.trim() || title.length > 120 || /[\r\n]/.test(title) ||
      !body.trim() || body.length > 6000 || !areas.includes(area) || !["Once", "Often", "Sometimes"].includes(frequency))
    return null;
  // The reports service renders allowlisted diagnostics. Reject markup outside
  // its one fixed template even if the authenticated caller is compromised.
  if (diagnostics && (diagnostics.length > 16384 ||
      !/^\n\n<details>\n<summary>App diagnostics<\/summary>\n\n~~~text\n[^~<>@`]+\n~~~\n\n<\/details>$/.test(diagnostics)))
    return null;
  // Only accept a random identifier. Callers cannot choose a host, path or link text.
  const media = hasMedia
    ? "\n\n[Download attached media](https://twidget-bridge-production.up.railway.app/problem-reports/media/" +
      data.mediaToken + ") · Expires 7 days after submission."
    : "";
  return {
    title: "[In-app report] " + literal(title),
    body: "Submitted by a Twidget user.\n\nCategory: " + area + " · Frequency: " + frequency +
      "\n\n```\n" + literal(body) + "\n```" + diagnostics + media,
    labels: ["user-report", "needs-triage"],
  };
}

// One replica, persistent volume. Bound the damage even if the caller loses its
// own budget database. Do not repeat an ambiguous GitHub write.
export function createSigner(env, db, client = github(env)) {
  const repo = target(env.RAILWAY_ENVIRONMENT_NAME);
  const credential = env.REPORT_REQUEST_KEY_SHA256;
  if (!/^[a-f0-9]{64}$/.test(credential)) throw new Error("Invalid caller configuration");
  const enabled = env.REPORT_PUBLISH_ENABLED === "true";
  db.exec("CREATE TABLE IF NOT EXISTS requests (digest BLOB PRIMARY KEY, at INTEGER NOT NULL, number INTEGER)");
  const count = db.prepare("SELECT count(*) AS n FROM requests WHERE at>?");
  const server = createServer(async (req, res) => {
    function respond(status, result = {}) {
      res.writeHead(status, { "Content-Type": "application/json", "Cache-Control": "no-store" });
      res.end(JSON.stringify(result));
    }
    try {
      const auth = /^Bearer ([a-f0-9]{64})$/.exec(req.headers.authorization || "");
      if (!auth || !timingSafeEqual(hash(auth[1]), Buffer.from(credential, "hex"))) return respond(403);
      if (req.method === "GET" && req.url === "/status") return respond(200, { repo: repo.name, enabled });
      if (req.method !== "POST" || req.url !== "/issues") return respond(404);
      if (!enabled) return respond(403);
      if (req.headers["content-type"] !== "application/json") return respond(415);
      const size = Number(req.headers["content-length"]);
      if (!Number.isSafeInteger(size) || size <= 0 || size > 65536) return respond(413);
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      let data;
      try { data = JSON.parse(Buffer.concat(chunks).toString()); }
      catch { return respond(400); }
      const payload = issue(data, repo);
      if (!payload) return respond(400);
      const digest = hash(JSON.stringify([repo.id, data.id, payload]));
      const now = Math.floor(Date.now() / 1000);
      db.prepare("DELETE FROM requests WHERE at<=?").run(now - 7 * 86400);
      const previous = db.prepare("SELECT number FROM requests WHERE digest=?").get(digest);
      if (previous) return previous.number ? respond(201, { number: previous.number }) : respond(409);
      if (count.get(now - 3600).n >= 10 || count.get(now - 86400).n >= 50) return respond(429);
      db.prepare("INSERT INTO requests (digest,at) VALUES (?,?)").run(digest, now);
      const number = await client.create(payload);
      db.prepare("UPDATE requests SET number=? WHERE digest=?").run(number, digest);
      respond(201, { number });
    } catch {
      // Never return SDK responses, request headers or signing errors.
      respond(502);
    }
  });
  server.requestTimeout = 15000;
  server.headersTimeout = 5000;
  return server;
}
