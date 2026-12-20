import assert from "node:assert/strict";
import { once } from "node:events";
import test from "node:test";
import express from "express";
import { mountProblemReports } from "../src/problem-reports.js";

function form() {
  const data = new FormData();
  data.append("id", crypto.randomUUID());
  data.append("title", "Refresh fails @someone");
  data.append("body", "Tap refresh\n```\n![](https://example.org) @someone");
  data.append("area", "Widgets");
  data.append("frequency", "Often");
  return data;
}

async function setup(t, { key = "testing", token = "github", teamId = "team", failUpload = false, wrongProject = false } = {}) {
  const app = express();
  const issues = [], attachments = [], uploads = [], updates = [];
  const values = new Map();
  const redisClient = {
    async get(key) { return values.get(key); },
    async set(key, value, options) {
      if (options.NX && values.has(key)) return null;
      values.set(key, value);
      return "OK";
    },
    async eval(_script, { keys: [key] }) {
      const count = (values.get(key) || 0) + 1;
      values.set(key, count);
      return [count, 3600000];
    },
  };
  async function request(url, options) {
    if (options.method === "PUT") {
      assert.equal(options.headers.get("Authorization"), null);
      assert.equal(options.headers.get("x-signed"), "value");
      uploads.push(options.body);
      if (failUpload && uploads.length === 2) return new Response(null, { status: 500 });
      return new Response();
    }
    if (url === "https://api.github.com/repos/thatjoshguy67/twidget/issues") {
      assert.equal(options.headers.Authorization, "Bearer github");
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
      assert.equal(variables.url, "https://github.com/thatjoshguy67/twidget/issues/987");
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
  mountProblemReports(app, { key, token, teamId, redisClient, request });
  const server = app.listen(0, "127.0.0.1");
  t.after(() => server.close());
  await once(server, "listening");
  const post = body => fetch(`http://127.0.0.1:${server.address().port}/problem-reports`, { method: "POST", body });
  return { issues, updates, uploads, attachments, post };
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
  assert.doesNotMatch(JSON.stringify(issues[0]), /private\.invalid|diagnostics|personal-name|@someone|Linear|TJG-1|attachment/i);
  assert.match(issues[0].body, /Category: Widgets · Frequency: Often/);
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
  assert.equal((await post(data)).status, 429);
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
  assert.match(issues[0].body, /Category: AI · Frequency: Once/);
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
  const { body } = issues[0];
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
  assert.equal((await post(data)).status, 201);
  assert.doesNotMatch(issues[1].body, /App diagnostics|TIMEOUT/);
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
