import assert from "node:assert/strict";
import { createHash, generateKeyPairSync, sign } from "node:crypto";
import { once } from "node:events";
import test from "node:test";
import express from "express";
import { Ledger } from "../src/ledger.js";
import { destination, issuePublisher } from "../src/github-app.js";
import { reportPolicy } from "../src/report-authorization.js";
import { mountProblemReports, publish } from "../src/problem-reports.js";

function form() {
  const data = new FormData();
  data.append("id", crypto.randomUUID());
  data.append("title", "Refresh fails");
  data.append("body", "Tap refresh\n```\nunexpected output");
  data.append("area", "Widgets");
  data.append("frequency", "Often");
  return data;
}

async function setup(t, { environment = "production", releaseSigners = "b".repeat(64), realVerifier = false, dbFails = false, token = "github", fail = false } = {}) {
  const app = express();
  const issues = [];
  const db = new Ledger(":memory:", Buffer.alloc(32));
  t.after(() => db.db.close());
  if (dbFails) db.limit = () => { throw new Error("storage offline"); };
  async function request(url, options) {
    assert.equal(url, "http://twidget-report-signer.railway.internal:8080/issues");
    assert.equal(options.headers.Authorization, "Bearer " + "c".repeat(64));
    issues.push(JSON.parse(options.body));
    if (fail) return new Response(null, { status: 502 });
    return Response.json({ number: 987 }, { status: 201 });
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
  const config = { createIssue: token && issuePublisher({ REPORT_SIGNER_KEY: "c".repeat(64), REPORT_PUBLISH_ENABLED: "true" }, request), db,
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
  return { issues, base, post, prepare, authorize, upload, db, alerts, config, calls: () => issues.length };
}

test("private files stay encrypted in Railway and only the public fields reach the signer", async t => {
  const { issues, post, db } = await setup(t);
  const data = form();
  data.append("bug", new Blob(["private diagnostics"]), "personal-name.txt");
  data.append("media", new Blob([Buffer.from([255,216,255,0])]), "private.jpg");
  assert.deepEqual(await (await post(data)).json(), { reference: "GH-987" });
  assert.equal(issues.length, 1);
  assert.deepEqual(Object.keys(issues[0]).sort(), ["area", "body", "diagnostics", "frequency", "id", "title"]);
  assert.doesNotMatch(JSON.stringify(issues[0]), /private diagnostics|personal-name/);
  const row = db.db.prepare("SELECT * FROM review").get();
  assert.equal(row.reason, "GH-987");
  assert.equal(Buffer.from(row.payload).includes("private diagnostics"), false);
  assert.deepEqual(db.read(row.id).files.map(f => f.filename), ["media.jpg", "bug-report.txt"]);
});

test("opted-in media links work immediately after automatic filing, expire from intake and never expose bug files", async t => {
  const { issues, base, post, db } = await setup(t);
  const data = form();
  const bytes = Buffer.from("0000ftypmp42video");
  data.set("publicMedia", new Blob([bytes]), "alice.mp4");
  data.set("bug", new Blob(["private diagnostics"]), "personal.txt");
  data.set("publicDiagnostics", JSON.stringify(diagnostics()));
  const receipt = await (await post(data)).json();
  assert.equal(receipt.reference, "GH-987");
  assert.deepEqual(await (await post(data)).json(), receipt);
  const row = db.db.prepare("SELECT * FROM review").get();
  assert.equal(row.reason, "GH-987");
  const report = db.read(row.id);
  const url = base + "/media/" + report.mediaToken;
  assert.equal(issues.length, 1);
  assert.equal(issues[0].mediaToken, report.mediaToken);
  assert.match(issues[0].diagnostics, /App diagnostics/);
  assert.doesNotMatch(JSON.stringify(issues[0]), /alice|private diagnostics|personal.txt/);
  const response = await fetch(url);
  assert.equal(response.headers.get("content-disposition"), 'attachment; filename="media.mp4"');
  assert.deepEqual(Buffer.from(await response.arrayBuffer()), bytes);
  assert.equal((await fetch(url + "/1")).status, 404);
  assert.equal((await fetch(base + "/media/" + "a".repeat(43))).status, 404);
  db.set("paused", "manual", { EX: 100 });
  assert.equal((await fetch(url)).status, 404);
  db.now = () => row.expires;
  assert.equal((await fetch(url)).status, 404);
});

test("media retries use the original stored token after a definite failure", async t => {
  const app = await setup(t);
  const data = form();
  data.set("publicMedia", new Blob([Buffer.from([255,216,255,1])]));
  const create = app.config.createIssue;
  app.config.createIssue = async () => new Response(null, { status: 429 });
  assert.equal((await app.post(data)).status, 502);
  app.config.createIssue = create;
  assert.deepEqual(await (await app.post(data)).json(), { reference: "GH-987" });
  assert.equal((await fetch(app.base + "/media/" + app.issues[0].mediaToken)).status, 200);
});

test("media consent does not override text moderation", async t => {
  const app = await setup(t);
  const data = form();
  data.set("body", "contact someone@example.com");
  data.set("publicMedia", new Blob([Buffer.from([255,216,255,1])]));
  assert.match((await (await app.post(data)).json()).reference, /^REVIEW-/);
  const row = app.db.db.prepare("SELECT id,reason FROM review").get();
  assert.equal(row.reason, "sensitive");
  assert.equal(app.calls(), 0);
  assert.equal((await fetch(app.base + "/media/" + app.db.read(row.id).mediaToken)).status, 404);
});

test("failed or ambiguous publication never exposes media or repeats a GitHub write", async t => {
  const app = await setup(t, { fail: true });
  const data = form();
  data.set("publicMedia", new Blob([Buffer.from([255,216,255,1])]));
  await app.post(data);
  const report = app.db.read(app.db.db.prepare("SELECT id FROM review").get().id);
  await assert.rejects(publish(report, app.config));
  await assert.rejects(publish(report, app.config));
  assert.equal(app.issues.length, 1);
  assert.equal((await fetch(app.base + "/media/" + report.mediaToken)).status, 404);
});

test("release media consent cannot be inferred from old fields or used on staging", async t => {
  const data = form();
  const image = new Blob([Buffer.from([255,216,255,0])]);
  data.set("publicMedia", image);
  const staging = await setup(t, { environment: "staging" });
  assert.equal((await staging.post(data)).status, 400);
  assert.equal((await fetch(staging.base + "/media/" + "a".repeat(43))).status, 404);
  const app = await setup(t);
  data.set("media", image);
  assert.equal((await app.post(data)).status, 400);
  data.delete("publicMedia");
  assert.deepEqual(await (await app.post(data)).json(), { reference: "GH-987" });
  assert.equal(app.issues[0].mediaToken, undefined);
  data.delete("media");
  data.set("publicMedia", image);
  assert.match((await (await app.post(data)).json()).reference, /^REVIEW-/);
});

test("reject malformed, oversized and disguised files before publication", async t => {
  const { post, issues } = await setup(t);
  for (const [name, value] of [["title", "  "], ["media", new Blob(["script"], { type: "image/png" })],
    ["publicMedia", new Blob(["script"])], ["bug", new Blob([new Uint8Array(5 * 1024 * 1024 + 1)])]]) {
    const data = form();
    data.set(name, value);
    assert.equal((await post(data)).status, 400);
  }
  assert.equal(issues.length, 0);
});

test("legacy reports keep app logs private and separate from imported bug files", async t => {
  const { post, issues, db } = await setup(t);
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
  assert.deepEqual(db.read(issues[0].id).files.map(f => f.filename), ["bug-report.txt", "app-logs.txt"]);
});

test("missing GitHub credentials never fall back to team-wide outbound sync", async t => {
  const { post } = await setup(t, { token: "" });
  assert.equal((await post(form())).status, 404);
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
  const { post, issues, db } = await setup(t);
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
  assert.deepEqual(db.read(issues[0].id).files.map(f => f.filename), ["bug-report.txt"]);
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
  const app = await setup(t, { environment: "staging", token: "" });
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

test("staging allows ten reports per installation in a rolling day and still limits the network to five per hour", async t => {
  const app = await setup(t, { environment: "staging" });
  let now = app.db.now();
  const start = now;
  app.db.now = () => now;
  async function submit(body, expected) {
    const data = form();
    data.set("body", body);
    assert.equal((await app.post(data)).status, expected);
  }
  for (let i = 0; i < 10; i++) {
    if (i === 5) {
      await submit("network limit", 429);
      now = start + 3600;
    }
    await submit("test " + i, 201);
    now += 61;
  }
  now = start + 86400 - 1;
  await submit("daily limit", 429);
  now++;
  await submit("slot reopened", 201);
  await submit("only one slot reopened", 429);
  assert.equal(app.issues.length, 11);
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

test("dashboard and Brief recovery steps render without private payloads", async t => {
  const { post, issues } = await setup(t);
  const data = form();
  const events = [
    { event: "HTTP", operation: "VX_TIMELINE", status: 200, maxMs: 42 },
    { event: "HTTP", operation: "BRIDGE_FOLLOWERS", status: 429, maxMs: 100, retrySeconds: 23 },
    { event: "BRIDGE_COOLDOWN", operation: "BRIDGE_ACTIVITY", retrySeconds: 17 },
    { event: "FOLLOWERS_CACHE" }, { event: "BRIEF_RETRY" }, { event: "BRIEF_REPAIR" },
    { event: "BRIEF_REPAIR_FAILED" }, { event: "BRIEF_COOLDOWN", retrySeconds: 60 },
    { event: "BRIEF_CLOUD_FAILURE", reason: "QUOTA" },
  ].map((entry, at) => ({ at, count: 1, ...entry, message: "private prompt" }));
  data.set("publicDiagnostics", JSON.stringify({ ...diagnostics(), events }));
  assert.equal((await post(data)).status, 201);
  const rendered = issues[0].diagnostics;
  assert.match(rendered, /vxTwitter timeline · HTTP 200/);
  assert.match(rendered, /HTTP 429 .*retry in 23 s/);
  assert.match(rendered, /skipped during cooldown · Server activity · retry in 17 s/);
  assert.match(rendered, /Top Followers used the last completed ranking/);
  assert.match(rendered, /Brief repair still incomplete/);
  assert.match(rendered, /Brief cloud request failed · quota/);
  assert.doesNotMatch(rendered, /private|prompt|secret/);
});
