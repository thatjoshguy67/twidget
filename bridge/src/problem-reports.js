import { createHash } from "node:crypto";
import express from "express";
import { LocalFixedWindowLimiter, RedisFixedWindowLimiter } from "./infrastructure.js";
import { rateLimit } from "./http-policy.js";

const MiB = 1024 * 1024;
const areas = ["AI", "UI", "Widgets", "Dashboard", "Data Sources", "Bridge", "Accounts", "Other"];
const frequencies = ["Once", "Often", "Sometimes"];
const lookup = `query ReportContext($id: ID!) {
  viewer { id }
  teams(first: 1, filter: {key: {eq: "THA"}}) { nodes {
    id
    projects(first: 1, filter: {name: {eq: "Twidget"}}) { nodes { id } }
    states(first: 1, filter: {name: {eq: "Todo"}}) { nodes { id } }
  } }
  issueLabels(first: 100) { nodes { id name team { id } } }
  issues(first: 1, includeArchived: true, filter: {id: {eq: $id}}) { nodes {
    identifier attachments(first: 20) { nodes { id } }
  } }
}`;

function reportId(...parts) {
  // Stable UUIDs let retries resume after an ambiguous network failure.
  // Never let a caller supply an existing Linear issue or attachment ID.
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

async function parseReport(req) {
  const form = await new Response(req.body, { headers: { "content-type": req.get("content-type") } }).formData();
  const fields = [...form.keys()];
  if (new Set(fields).size !== fields.length || fields.some(k => !["id", "title", "body", "area", "frequency", "media", "bug", "logs"].includes(k)))
    throw new Error("invalid_fields");
  const nonce = form.get("id");
  const title = form.get("title").trim();
  const body = form.get("body").trim();
  const area = form.get("area");
  const frequency = form.get("frequency");
  if (!/^[a-f0-9-]{36}$/.test(nonce) || !title || title.length > 120 || /[\r\n]/.test(title) ||
      !body || body.length > 6000 || !areas.includes(area) || !frequencies.includes(frequency)) throw new Error("invalid_report");
  const files = [];
  const limits = { media: 10 * MiB, bug: 5 * MiB, logs: 16 * 1024 };
  const names = { media: "media", bug: "bug-report", logs: "app-logs" };
  for (const field of Object.keys(limits)) {
    if (!form.has(field)) continue;
    const file = form.get(field);
    if (!file.size || file.size > limits[field]) throw new Error("invalid_size");
    const bytes = Buffer.from(await file.arrayBuffer());
    const [contentType, extension] = fileType(field, bytes);
    files.push({ bytes, contentType, filename: names[field] + "." + extension });
  }
  const id = reportId(nonce, title, body, area, frequency, ...files.flatMap(f => [f.filename, f.bytes]));
  return { id, title, body, area, frequency, files };
}

async function submit(report, key, request, res) {
  const { id, title, body, area, frequency, files } = report;
  const signal = AbortSignal.timeout(60_000);
  async function graphql(query, variables) {
    const result = await request("https://api.linear.app/graphql", {
      method: "POST", signal, redirect: "error",
      headers: { Authorization: key, "Content-Type": "application/json" },
      body: JSON.stringify({ query, variables }),
    });
    const json = result.ok ? await result.json() : null;
    if (!json?.data || json.errors?.length) {
      console.warn("Report integration failed", query.split(/[ (]/)[1], result.status);
      throw new Error("linear_error");
    }
    return json.data;
  }

  const context = await graphql(lookup, { id });
  let issue = context.issues.nodes[0];
  if (!issue) {
    const team = context.teams.nodes[0];
    const labels = context.issueLabels.nodes.filter(l => !l.team || l.team.id === team.id);
    // Reports are published under a service identity. Treat user input as literal text.
    const literal = text => text.replaceAll("@", "＠").replaceAll("`", "ˋ");
    const input = {
      id, teamId: team.id, projectId: team.projects.nodes[0].id, stateId: team.states.nodes[0].id,
      assigneeId: context.viewer.id, priority: 3,
      // AI and Other are kept in the issue even when there is no exact Area label.
      labelIds: ["Bug", area].flatMap(name => labels.filter(l => l.name === name).map(l => l.id)),
      title: "[In-app report] " + literal(title),
      description: `Submitted by a Twidget user.\n\nCategory: ${area} · Frequency: ${frequency}` + "\n\n```\n" + literal(body) + "\n```" +
        (files.length ? "\n\nAttachments are handled privately in Linear." : ""),
    };
    const { issueCreate } = await graphql(`mutation ReportIssue($input: IssueCreateInput!) {
      issueCreate(input: $input) { success issue { identifier } }
    }`, { input });
    if (!issueCreate.success) throw new Error("issue_failed");
    issue = issueCreate.issue;
  }
  for (const { bytes, contentType, filename } of files) {
    const attachmentId = reportId(id, filename);
    if (issue.attachments?.nodes.some(a => a.id === attachmentId)) continue;
    const { fileUpload } = await graphql(`mutation ReportFile($contentType: String!, $filename: String!, $size: Int!) {
      fileUpload(contentType: $contentType, filename: $filename, size: $size, makePublic: false) {
        success uploadFile { uploadUrl assetUrl headers { key value } }
      }
    }`, { contentType, filename, size: bytes.length });
    if (!fileUpload.success) throw new Error("file_failed");
    const { uploadUrl, assetUrl, headers } = fileUpload.uploadFile;
    const uploadHeaders = new Headers({ "Content-Type": contentType, "Cache-Control": "public, max-age=31536000" });
    for (const header of headers) uploadHeaders.set(header.key, header.value);
    const upload = await request(uploadUrl, { method: "PUT", body: bytes, headers: uploadHeaders, signal, redirect: "error" });
    if (!upload.ok) {
      console.warn("Report upload failed", upload.status);
      throw new Error("upload_failed");
    }
    const { attachmentCreate } = await graphql(`mutation ReportAttachment($input: AttachmentCreateInput!) {
      attachmentCreate(input: $input) { success }
    }`, { input: { id: attachmentId, issueId: id, title: filename, url: assetUrl } });
    if (!attachmentCreate.success) throw new Error("attachment_failed");
  }
  res.status(201).json({ reference: issue.identifier });
}

export function mountProblemReports(app, { key, redisClient, request = fetch }) {
  if (!key) return;
  const windowMs = 3600000;
  const limiter = redisClient
    ? new RedisFixedWindowLimiter({ client: redisClient, prefix: "twidget:reports", windowMs })
    : new LocalFixedWindowLimiter({ windowMs, maxKeys: 2000 });
  let active = 0;
  app.post("/problem-reports", rateLimit(limiter, 3), async (req, res, next) => {
    if (!req.is("multipart/form-data")) return res.sendStatus(415);
    if (active >= 2) return res.sendStatus(503);
    active++;
    res.once("close", () => { active--; });
    next();
  }, express.raw({ type: "multipart/form-data", limit: "16mb", inflate: false }), async (req, res) => {
    let report;
    try { report = await parseReport(req); }
    catch { return res.status(400).json({ error: "invalid_report" }); }
    try {
      const budget = await limiter.take("global");
      if (budget.capacityReached || budget.count > 30) return res.sendStatus(429);
      await submit(report, key, request, res);
    } catch {
      // Never log user input, signed URLs, vendor responses or credentials.
      res.status(502).json({ error: "report_incomplete" });
    }
  }, (error, _req, res, _next) => res.sendStatus(error.status === 413 ? 413 : 400));
}
