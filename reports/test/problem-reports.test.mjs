import assert from "node:assert/strict";
import { createHash, generateKeyPairSync, sign } from "node:crypto";
import { once } from "node:events";
import test from "node:test";
import express from "express";
import { Ledger } from "../src/ledger.js";
import { destination, issuePublisher } from "../src/github-app.js";
import { reportPolicy } from "../src/report-authorization.js";
import { mountProblemReports } from "../src/problem-reports.js";

function form() {
  const data = new FormData();
  data.append("id", crypto.randomUUID());
  data.append("title", "Refresh fails");
  data.append("body", "Tap refresh\n```\nunexpected output");
  data.append("area", "Widgets");
  data.append("frequency", "Often");
  return data;
}

async function setup(t, { environment = "production", releaseSigners = "b".repeat(64), realVerifier = false, dbFails = false, key = "testing", token = "github", teamId = "team", failUpload = false, wrongProject = false } = {}) {
  const app = express();
  const issues = [], attachments = [], uploads = [], updates = [];
  const db = new Ledger(":memory:", Buffer.alloc(32));
  t.after(() => db.db.close());
  if (dbFails) db.limit = () => { throw new Error("storage offline"); };
  const repo = destination(environment);
  let trackerCalls = 0;
  async function request(url, options) {
    trackerCalls++;
    if (options.method === "PUT") {
      assert.equal(options.headers.get("Authorization"), null);
      assert.equal(options.headers.get("x-signed"), "value");
      uploads.push(options.body);
      if (failUpload && uploads.length === 2) return new Response(null, { status: 500 });
      return new Response();
    }
    if (url === "http://twidget-report-signer.railway.internal:8080/issues") {
      assert.equal(options.headers.Authorization, "Bearer " + "c".repeat(64));
      issues.push(JSON.parse(options.body));
      return Response.json({ number: 987 }, { status: 201 });
    }
    assert.equal(url, "https://api.linear.app/graphql");
    assert.equal(options.headers.Authorization, "testing");
    const { query, variables } = JSON.parse(options.body);
    let data;
    if (query.includes("query ReportContext")) {
      assert.match(query, /team\(id: \$teamId\)/);
      assert.equal(variables.teamId, teamId);
      data = {
        viewer: { id: "owner" },
        team: { id: "team", projects: { nodes: [{ id: "project" }] }, states: { nodes: [{ id: "todo" }] } },
        issueLabels: { nodes: [{ id: "bug", name: "Bug" }, { id: "widgets", name: "Widgets" }] },
      };
    } else if (query.includes("query ReportMirror")) {
      assert.equal(variables.url, "https://github.com/" + repo + "/issues/987");
      data = { attachmentsForURL: { nodes: [{ issue: {
        id: "mirror", identifier: "TJG-1", team: { id: "team" }, attachments: { nodes: attachments },
        project: wrongProject ? { id: "other" } : updates.length ? { id: "project" } : null,
      } }] } };
    } else if (query.includes("mutation ReportTriage")) {
      assert.equal(variables.id, "mirror");
      updates.push(variables.input);
      data = { issueUpdate: { success: true } };
    } else if (query.includes("mutation ReportFile")) {
      assert.match(query, /makePublic: false/);
      data = { fileUpload: { success: true, uploadFile: {
        uploadUrl: "https://storage.invalid", assetUrl: "https://private.invalid/" + variables.filename,
        headers: [{ key: "x-signed", value: "value" }],
      } } };
    } else if (query.includes("mutation ReportAttachment")) {
      attachments.push(variables.input);
      data = { attachmentCreate: { success: true } };
    }
    return Response.json({ data });
  }
  const { privateKey, publicKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  // Keep real signature, request binding and nonce checks. Only the hardware
  // certificate and external revocation service are replaced in local fixtures.
  const attestation = {
    status: { async get() { return new Map(); } },
    ...(!realVerifier && { checkKey: () => publicKey.export({ format: "pem", type: "spki" }) }),
  };
  const installationPair = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const installation = installationPair.publicKey.export({ type: "spki", format: "der" }).toString("base64");
  const alerts = [];
  const config = { key, actorId: "owner", projectId: "project", createIssue: token && issuePublisher({ REPORT_SIGNER_KEY: "c".repeat(64), REPORT_PUBLISH_ENABLED: "true" }, request), teamId, db, request,
    reportEnvironment: environment, attestation, releaseSigners, alert: code => alerts.push(code) };
  mountProblemReports(app, config);
  const server = app.listen(0, "127.0.0.1");
  t.after(() => server.close());
  await once(server, "listening");
  const base = `http://127.0.0.1:${server.address().port}/problem-reports`;
  const authorize = proof => fetch(base + "/authorize", {
    method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(proof),
  });
  const upload = ({ body, type, grant }) => fetch(base, { method: "POST", body, headers: {
    "Content-Type": type, ...(grant && { Authorization: "Bearer " + grant }),
  } });
  async function prepare(form) {
    const response = new Response(form);
    const type = response.headers.get("content-type");
    const body = Buffer.from(await response.arrayBuffer());
    const digest = createHash("sha256").update(type + "\n").update(body).digest("base64url");
    const start = await fetch(base + "/challenge", { method: "POST" });
    if (!start.ok) return { error: start };
    const { challenge } = await start.json();
    const message = Buffer.from(["twidget-report-v2", challenge, digest, installation].join("\n"));
    const signature = sign("sha256", message, privateKey);
    const installationSignature = sign("sha256", message, installationPair.privateKey).toString("base64");
    const proof = { installation, installationSignature, chain: ["A".repeat(128), "B".repeat(128)], challenge, digest, signature: signature.toString("base64") };
    return { body, type, proof };
  }
  async function post(form) {
    const prepared = await prepare(form);
    if (prepared.error) return prepared.error;
    const response = await authorize(prepared.proof);
    if (!response.ok) return response;
    const { grant } = await response.json();
    return upload({ ...prepared, grant });
  }
  return { issues, updates, uploads, attachments, post, prepare, authorize, upload, db, alerts, config, calls: () => trackerCalls };
}

test("no configured credential leaves the reporting endpoint disabled", async t => {
  const { post } = await setup(t, { key: "" });
  assert.equal((await post(form())).status, 404);
});

test("team configuration must match before creating a public issue", async t => {
  const missing = await setup(t, { teamId: "" });
  assert.equal((await missing.post(form())).status, 404);
  const mismatch = await setup(t, { teamId: "different" });
  assert.equal((await mismatch.post(form())).status, 502);
  assert.equal(mismatch.issues.length, 0);
});

test("public text is attributed to a user and isolated from markup and private attachments", async t => {
  const { issues, post, attachments, updates } = await setup(t);
  const data = form();
  data.append("bug", new Blob(["private diagnostics"]), "personal-name.txt");
  const response = await post(data);
  assert.equal(response.status, 201);
  assert.deepEqual(await response.json(), { reference: "GH-987" });
  assert.equal(updates[0].projectId, "project");
  assert.equal(updates[0].stateId, "todo");
  assert.deepEqual(updates[0].addedLabelIds, ["bug", "widgets"]);
  assert.doesNotMatch(JSON.stringify(issues[0]), /private\.invalid|private diagnostics|personal-name|@someone|Linear|TJG-1|attachment/i);
  assert.equal(issues[0].area, "Widgets");
  assert.equal(issues[0].frequency, "Often");
  assert.match(issues[0].body, /Tap refresh/);
  assert.equal(attachments[0].title, "bug-report.txt");
  assert.equal(attachments[0].issueId, "mirror");
});

test("partial failure and lost response retries reuse the issue and skip finished attachments", async t => {
  const { post, uploads, attachments, issues } = await setup(t, { failUpload: true });
  const data = form();
  data.append("media", new Blob([new Uint8Array([255, 216, 255, 0])]), "photo.jpg");
  data.append("bug", new Blob(["diagnostics"]), "report.txt");
  assert.equal((await post(data)).status, 502);
  for (let attempt = 0; attempt < 2; attempt++) {
    const result = await post(data);
    assert.equal(result.status, 201);
    assert.deepEqual(await result.json(), { reference: "GH-987" });
  }
  assert.equal(issues.length, 1);
  assert.equal(uploads.length, 3);
  assert.deepEqual(attachments.map(a => a.title), ["media.jpg", "bug-report.txt"]);
  assert.equal((await post(data)).status, 201);
});

test("reject malformed, oversized and disguised files before contacting Linear", async t => {
  const { post, issues, uploads } = await setup(t);
  for (const [name, value] of [["title", "  "], ["media", new Blob(["script"], { type: "image/png" })],
    ["bug", new Blob([new Uint8Array(5 * 1024 * 1024 + 1)])]]) {
    const data = form();
    data.set(name, value);
    assert.equal((await post(data)).status, 400);
  }
  assert.equal(issues.length + uploads.length, 0);
});

test("legacy reports keep app logs private and separate from imported bug files", async t => {
  const { post, issues, attachments } = await setup(t);
  const data = form();
  data.set("area", "AI");
  data.delete("frequency");
  assert.equal((await post(data)).status, 400);
  data.set("frequency", "Once");
  data.append("logs", new Blob(["AI_LOCAL_FAILURE"]), "logs.txt");
  data.append("bug", new Blob(["user attachment"]), "private.txt");
  assert.equal((await post(data)).status, 201);
  assert.equal(issues[0].area, "AI");
  assert.equal(issues[0].frequency, "Once");
  assert.doesNotMatch(issues[0].body, /AI_LOCAL_FAILURE|user attachment/);
  assert.deepEqual(attachments.map(a => a.title), ["bug-report.txt", "app-logs.txt"]);
});

test("missing GitHub credentials never fall back to team-wide outbound sync", async t => {
  const { post } = await setup(t, { token: "" });
  assert.equal((await post(form())).status, 404);
});

test("an unexpected Linear project cannot receive files or triage changes", async t => {
  const { post, issues, updates, uploads } = await setup(t, { wrongProject: true });
  const data = form();
  data.set("logs", new Blob(["private logs"]), "logs.txt");
  assert.equal((await post(data)).status, 502);
  assert.equal((await post(data)).status, 502);
  assert.equal(issues.length, 1);
  assert.equal(updates.length + uploads.length, 0);
});

function diagnostics() {
  return {
    schema: 1, version: "1.4.0-dev.20261220.1258", flavor: "github", api: 36,
    window: "compact", landscape: false, dark: true, font: "default",
    source: "FxTwitter", sharedHistory: true, refreshMinutes: 15, onLaunch: true,
    origin: "REVIEW / private-reason", exits: [4, 6], crashVersion: "1.4.0",
    trace: ["IllegalArgumentException", "com.tjg.twidget.main.Example.bind:87",
      "com.tjg.twidget.main.Example.privateToken:123", "secret@example.invalid", "RuntimeException: private message"],
    url: "https://private.invalid/api?key=secret", device: "personal-device",
    events: [
      { at: 1, event: "REFRESH_START", count: 1 },
      { at: 3, event: "HTTP", operation: "FX_PROFILE", status: 429, count: 12, maxMs: 420, body: "secret" },
      { at: 4, event: "HTTP", operation: "OPENAI_GENERATE", failure: "TIMEOUT", count: 1, maxMs: 10000 },
      { at: 5, event: "REVIEW_FAILURE", reason: "QUOTA", count: 1 },
    ],
  };
}

test("public logs become bounded inline diagnostics, never a file, even when retrying", async t => {
  const { post, issues, uploads, attachments } = await setup(t);
  const data = form();
  data.set("publicDiagnostics", JSON.stringify(diagnostics()));
  data.set("bug", new Blob(["private contents"]), "secret.txt");
  assert.equal((await post(data)).status, 201);
  assert.equal((await post(data)).status, 201);
  assert.equal(issues.length, 1);
  const body = issues[0].diagnostics;
  assert.match(body, /<summary>App diagnostics<\/summary>/);
  assert.match(body, /Reported from: review/);
  assert.match(body, /Recent Android exits: crash, ANR/);
  assert.match(body, /IllegalArgumentException\ncom.tjg.twidget.main.Example.bind:87/);
  assert.match(body, /Requests: HTTP 429 ×12, TIMEOUT ×1/);
  assert.match(body, /\+3s  FxTwitter profile · HTTP 429 \(rate limited\) · max 420 ms ×12/);
  assert.match(body, /OpenAI generation · TIMEOUT/);
  assert.match(body, /review failure · quota/);
  assert.doesNotMatch(body, /private|secret|personal-device|example.invalid|app-logs/i);
  assert.equal(uploads.length, 1);
  assert.deepEqual(attachments.map(a => a.title), ["bug-report.txt"]);
  data.delete("publicDiagnostics");
  data.set("body", "A separate issue without logs");
  assert.equal((await post(data)).status, 201);
  assert.equal(issues[1].diagnostics, "");
});

test("reject mixed private/public logs, oversized fields and untrusted event text before publishing", async t => {
  const { post, issues } = await setup(t);
  const data = form();
  data.set("publicDiagnostics", JSON.stringify(diagnostics()));
  data.set("logs", new Blob(["private"]));
  assert.equal((await post(data)).status, 400);
  data.delete("logs");
  data.set("publicDiagnostics", " ".repeat(16384) + JSON.stringify(diagnostics()));
  assert.equal((await post(data)).status, 400);
  const value = diagnostics();
  value.events[1].operation = "FX_PROFILE\n@secret";
  data.set("publicDiagnostics", JSON.stringify(value));
  assert.equal((await post(data)).status, 400);
  assert.equal(issues.length, 0);
});

test("diagnostic schema rejects malformed JSON, invalid versions and file parts", async t => {
  const { post, issues } = await setup(t);
  for (const part of ["{", JSON.stringify({ ...diagnostics(), version: "1.0.0 secret" }),
    new Blob([JSON.stringify(diagnostics())])]) {
    const data = form();
    data.set("publicDiagnostics", part);
    assert.equal((await post(data)).status, 400);
  }
  assert.equal(issues.length, 0);
});

test("staging and production never trust each other's package and signing identity", () => {
  const release = "b".repeat(64);
  const debug = reportPolicy("staging", release);
  assert.equal(debug.packageName, "com.tjg.twidget.debug");
  assert.equal(debug.signingCertDigests.includes(release), false);
  assert.equal(reportPolicy(undefined, release), null);
  assert.equal(reportPolicy("production", ""), null);
  assert.equal(reportPolicy("production", release + "," + debug.signingCertDigests[0]), null);
  assert.deepEqual(reportPolicy("production", release), {
    packageName: "com.tjg.twidget", signingCertDigests: [release],
  });
});

test("staging reporting requires authorization even with valid multipart input", async t => {
  const prod = await setup(t, { environment: "production", releaseSigners: "" });
  assert.equal((await prod.post(form())).status, 404);
  assert.equal((await prod.upload({ body: form(), type: "multipart/form-data" })).status, 404);
  const app = await setup(t, { environment: "staging" });
  const data = await app.prepare(form());
  assert.equal((await app.upload(data)).status, 403);
  assert.equal((await app.upload({ ...data, grant: "a".repeat(43) })).status, 403);
  assert.equal(app.calls(), 0);
});

test("invalid attestation, stale challenges and modified signatures cannot mint grants", async t => {
  const real = await setup(t, { realVerifier: true });
  assert.equal((await real.post(form())).status, 403);
  assert.equal(real.calls(), 0);
  const app = await setup(t);
  const { proof } = await app.prepare(form());
  assert.equal((await app.authorize({ ...proof, digest: "a".repeat(43) })).status, 403);
  assert.equal((await app.authorize(proof)).status, 403);
  const stale = await app.prepare(form());
  app.db.db.exec("DELETE FROM kv");
  assert.equal((await app.authorize(stale.proof)).status, 403);
  assert.equal(app.calls(), 0);
});

test("each challenge and grant can be redeemed only once, even concurrently", async t => {
  const app = await setup(t);
  const prepared = await app.prepare(form());
  const auth = await Promise.all([app.authorize(prepared.proof), app.authorize(prepared.proof)]);
  assert.deepEqual(auth.map(r => r.status).sort(), [200, 403]);
  const { grant } = await auth.find(r => r.ok).json();
  const post = () => app.upload({ ...prepared, grant });
  const responses = await Promise.all([post(), post()]);
  assert.deepEqual(responses.map(r => r.status).sort(), [201, 403]);
  assert.equal(app.issues.length, 1);
});

test("the upload grant covers every file byte and the multipart content type", async t => {
  const app = await setup(t);
  for (const changeType of [false, true]) {
    const data = form();
    data.append("bug", new Blob(["private file"]), "test.txt");
    const upload = await app.prepare(data);
    const { grant } = await (await app.authorize(upload.proof)).json();
    if (changeType) upload.type += "; charset=utf-8";
    else upload.body[upload.body.indexOf("private file")] ^= 1;
    assert.equal((await app.upload({ ...upload, grant })).status, 403);
  }
  assert.equal(app.calls(), 0);
});

test("missing ledger blocks authorization without contacting trackers", async t => {
  const app = await setup(t, { dbFails: true });
  assert.equal((await app.post(form())).status, 503);
  assert.equal(app.calls(), 0);
});

test("staging only publishes to the sandbox, with no public issue link", async t => {
  const app = await setup(t, { environment: "staging" });
  const response = await app.post(form());
  assert.deepEqual(await response.json(), { reference: "DEBUG-987" });
  assert.equal(app.issues.length, 1);
  assert.equal(destination("staging"), "thatjoshguy67/twidget-reports-staging");
});

test("unprovisioned staging holds encrypted submissions with attachments and no external calls", async t => {
  const app = await setup(t, { environment: "staging", token: "", key: "", teamId: "" });
  const data = form();
  data.set("bug", new Blob(["private contents"]), "private.txt");
  const receipt = await (await app.post(data)).json();
  assert.match(receipt.reference, /^REVIEW-/);
  data.set("id", crypto.randomUUID());
  assert.deepEqual(await (await app.post(data)).json(), receipt);
  assert.equal(app.calls(), 0);
  const rows = app.db.db.prepare("SELECT * FROM review").all();
  assert.equal(rows.length, 1);
  assert.equal(Buffer.from(rows[0].payload).includes("Refresh fails"), false);
  assert.equal(app.db.read(rows[0].id).files[0].bytes.toString(), "private contents");
  app.db.now = () => Math.floor(Date.now()/1000) + 8 * 86400;
  app.db.purge();
  assert.throws(() => app.db.read(rows[0].id));
});

test("suspicious and sensitive submissions stay private, plain spam is denied", async t => {
  const app = await setup(t);
  for (const body of ["Contact test@example.com", "https://example.test/path", "token=examplevalue"]) {
    const data = form();
    data.set("body", body);
    assert.match((await (await app.post(data)).json()).reference, /^REVIEW-/);
  }
  const spam = form();
  spam.set("body", "a".repeat(150));
  assert.equal((await app.post(spam)).status, 400);
  assert.equal(app.calls(), 0);
});

test("a new nonce does not duplicate an identical submission or consume the installation budget", async t => {
  const app = await setup(t);
  for (const body of ["first", "first", "second", "third", "fourth"]) {
    const data = form();
    data.set("body", body);
    assert.equal((await app.post(data)).status, body === "fourth" ? 429 : 201);
  }
  assert.equal(app.issues.length, 3);
});

test("a changed installation key or signature cannot obtain an authorization", async t => {
  const app = await setup(t);
  const { proof } = await app.prepare(form());
  assert.equal((await app.authorize({ ...proof, installationSignature: "A".repeat(96) })).status, 403);
  const next = await app.prepare(form());
  assert.equal((await app.authorize({ ...next.proof, installation: undefined })).status, 403);
});

test("emergency pause holds new reports and cannot be bypassed by approval", async t => {
  const { pause } = await import("../src/moderation.js");
  const { publish } = await import("../src/problem-reports.js");
  const app = await setup(t);
  pause(app.db, "manual_pause");
  const data = form();
  assert.match((await (await app.post(data)).json()).reference, /^REVIEW-/);
  const { id } = app.db.db.prepare("SELECT id FROM review").get();
  const report = app.db.read(id);
  await assert.rejects(publish(report, app.config));
  assert.equal(app.calls(), 0);
  app.db.del("paused");
  assert.equal(await publish(report, app.config), "GH-987");
  assert.throws(() => app.db.read(id));
  assert.deepEqual(await (await app.post(data)).json(), { reference: "GH-987" });
  assert.equal(app.issues.length, 1);
});
