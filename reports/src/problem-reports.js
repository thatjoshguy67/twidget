import { createHash, randomBytes } from "node:crypto";
import { mountReportAuthorization, reportPolicy, verifyReportBody } from "./report-authorization.js";
import { renderDiagnostics } from "./report-diagnostics.js";
import express from "express";
import { day, network, rateLimit } from "./ledger.js";
import { admit, duplicateKey, reservePublication } from "./moderation.js";
import { mountPublicMedia } from "./public-media.js";

const MiB = 1024 * 1024;
const areas = ["AI", "UI", "Widgets", "Dashboard", "Data Sources", "Bridge", "Accounts", "Other"];
const frequencies = ["Once", "Often", "Sometimes"];

function reportId(...parts) {
  // Stable UUIDs let retries resume after an ambiguous network failure.
  const hash = createHash("sha256").update("twidget-report-v1");
  for (const part of parts) hash.update(String(part.length) + ":").update(part);
  const bytes = hash.digest();
  bytes[6] = (bytes[6] & 15) | 64;
  bytes[8] = (bytes[8] & 63) | 128;
  return bytes.toString("hex", 0, 16).replace(/^(.{8})(.{4})(.{4})(.{4})/, "$1-$2-$3-$4-");
}

function fileType(field, bytes) {
  const start = bytes.subarray(0, 12).toString("latin1");
  if (field !== "media") {
    if (field === "bug" && start.startsWith("PK\x03\x04")) return ["application/zip", "zip"];
    if (!bytes.includes(0)) {
      new TextDecoder("utf-8", { fatal: true }).decode(bytes);
      return ["text/plain", "txt"];
    }
  } else {
    if (start.startsWith("\x89PNG\r\n\x1a\n")) return ["image/png", "png"];
    if (start.startsWith("\xff\xd8\xff")) return ["image/jpeg", "jpg"];
    if (/^GIF8[79]a/.test(start)) return ["image/gif", "gif"];
    if (start.startsWith("RIFF") && start.endsWith("WEBP")) return ["image/webp", "webp"];
    if (start.slice(4, 8) === "ftyp" && /^(isom|iso[2-9]|mp4[12]|avc1|M4V )$/.test(start.slice(8)))
      return ["video/mp4", "mp4"];
    if (start.startsWith("\x1a\x45\xdf\xa3") && bytes.subarray(0, 128).includes("webm"))
      return ["video/webm", "webm"];
  }
  throw new Error("invalid_file");
}

async function parseReport(req, installation, environment) {
  const form = await new Response(req.body, { headers: { "content-type": req.get("content-type") } }).formData();
  const fields = [...form.keys()];
  if (new Set(fields).size !== fields.length || fields.some(k => !["id", "title", "body", "area", "frequency", "media", "publicMedia", "bug", "logs", "publicDiagnostics"].includes(k)))
    throw new Error("invalid_fields");
  const nonce = form.get("id");
  const title = form.get("title").trim();
  const body = form.get("body").trim();
  const area = form.get("area");
  const frequency = form.get("frequency");
  if (typeof nonce !== "string" || !/^[a-f0-9-]{36}$/.test(nonce) || !title || title.length > 120 || /[\r\n]/.test(title) ||
      !body || body.length > 6000 || !areas.includes(area) || !frequencies.includes(frequency)) throw new Error("invalid_report");
  const raw = form.get("publicDiagnostics");
  if (raw !== null && form.has("logs")) throw new Error("ambiguous_logs");
  const diagnostics = raw === null ? "" : renderDiagnostics(raw);
  // Only the release confirmation for publicMedia discloses public downloads.
  // The old media field, imported bug files and legacy logs stay private.
  const shareMedia = form.has("publicMedia");
  if (shareMedia && (environment !== "production" || form.has("media"))) throw new Error("invalid_media");
  const files = [];
  const limits = { media: 10 * MiB, bug: 5 * MiB, logs: 16 * 1024 };
  const names = { media: "media", bug: "bug-report", logs: "app-logs" };
  for (const field of Object.keys(limits)) {
    const name = field === "media" && shareMedia ? "publicMedia" : field;
    if (!form.has(name)) continue;
    const file = form.get(name);
    if (!file.size || file.size > limits[field]) throw new Error("invalid_size");
    const bytes = Buffer.from(await file.arrayBuffer());
    const [contentType, extension] = fileType(field, bytes);
    files.push({ bytes, contentType, filename: names[field] + "." + extension, publicMedia: name === "publicMedia" });
  }
  const id = reportId(installation, title, body, area, frequency, diagnostics,
    ...(shareMedia ? ["publicMedia"] : []), ...files.flatMap(f => [f.filename, f.bytes]));
  const mediaToken = shareMedia ? randomBytes(32).toString("base64url") : undefined;
  return { id, title, body, area, frequency, files, diagnostics, mediaToken };
}

async function githubIssue(report, { createIssue, db }, signal) {
  const receipt = "github:" + report.id;
  const saved = db.get(receipt);
  if (saved && saved !== "pending") return saved;
  if (saved || db.get("paused")) throw new Error("Publication unavailable");
  const existing = reservePublication(db, report.id);
  if (existing) return existing;
  const result = await createIssue(report, signal);
  if (result.status !== 201) {
    if (result.status >= 400 && result.status < 500) db.del(receipt);
    console.warn("Report GitHub issue failed", result.status);
    throw new Error("github_error");
  }
  const { number } = await result.json();
  if (!Number.isSafeInteger(number) || number <= 0) throw new Error("github_issue_missing");
  db.set(receipt, String(number), { EX: 7 * day });
  return number;
}

export async function publish(report, config) {
  const { db, createIssue } = config;
  if (!createIssue || db.get("paused")) throw new Error("Publication disabled");
  const lock = "busy:" + report.id;
  if (!db.set(lock, "1", { NX: true, EX: 120 })) throw new Error("In progress");
  try {
    const production = config.reportEnvironment === "production";
    if (!production && report.mediaToken) throw new Error("Public media disabled");
    const number = await githubIssue(report, config, AbortSignal.timeout(60_000));
    const reference = (production ? "GH-" : "DEBUG-") + number;
    db.atomic(() => {
      db.set("result:" + report.id, reference, { EX: 7 * day });
      config.projects?.add(Number(number));
      if (!report.files.length && reference.startsWith("GH-"))
        db.set(duplicateKey(report), reference, { EX: 7 * day });
      if (report.files.length) db.markPublished(report, reference);
      else db.remove(report.id);
    });
    return reference;
  } finally { db.del(lock); }
}

export function mountProblemReports(app, config) {
  const { db, reportEnvironment, releaseSigners, attestation, createIssue, alert } = config;
  const policy = reportPolicy(reportEnvironment, releaseSigners);
  if (!policy || !db || (!createIssue && reportEnvironment !== "staging")) return false;
  if (reportEnvironment === "production") mountPublicMedia(app, db);
  const authorize = mountReportAuthorization(app, db, policy, attestation);
  let active = 0;
  app.post("/problem-reports", rateLimit(db, "upload", 12), authorize, (req, res, next) => {
    if (!req.is("multipart/form-data")) return res.sendStatus(415);
    if (active >= 4) return res.sendStatus(503);
    active++;
    res.once("close", () => { active--; });
    next();
  }, express.raw({ type: "multipart/form-data", limit: "16mb", inflate: false }), verifyReportBody, async (req, res) => {
    const { installation } = res.locals;
    let report;
    try { report = await parseReport(req, installation, reportEnvironment); }
    catch { return res.status(400).json({ error: "invalid_report" }); }
    const decision = admit(db, report, installation, network(req), Boolean(createIssue), reportEnvironment);
    if (decision.alert) alert(decision.alert);
    if (decision.error) return res.sendStatus(decision.error);
    if (decision.reference) return res.status(201).json({ reference: decision.reference });
    try {
      // Retries parse a fresh random token. Publish the one stored with the original file.
      if (decision.retry && report.mediaToken) report = db.read(report.id);
      const reference = await publish(report, config);
      res.status(201).json({ reference });
    } catch {
      alert("delivery_failed");
      res.status(502).json({ error: "report_incomplete" });
    }
  }, (error, _req, res, _next) => res.sendStatus(error.type === "entity.too.large" ? 413 : 503));
  return true;
}
