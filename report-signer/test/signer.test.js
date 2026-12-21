import test from "node:test";
import assert from "node:assert/strict";
import { generateKeyPairSync, verify, createHash, randomUUID } from "node:crypto";
import { once } from "node:events";
import { DatabaseSync } from "node:sqlite";
import { github, target } from "../src/github.js";
import { createSigner } from "../src/service.js";

const { privateKey, publicKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
const key = "a".repeat(64);
const env = {
  REPORT_APP_CLIENT_ID: "client", REPORT_APP_INSTALLATION_ID: "123",
  RAILWAY_ENVIRONMENT_NAME: "staging", REPORT_PUBLISH_ENABLED: "true",
  REPORT_REQUEST_KEY_SHA256: createHash("sha256").update(key).digest("hex"),
};
const repo = target("staging");
function provider({ environment = env, actual = target(environment.RAILWAY_ENVIRONMENT_NAME), access = "write", count = 1 } = {}) {
  const repo = target(environment.RAILWAY_ENVIRONMENT_NAME);
  const issues = [], revoked = [];
  const request = async (url, options) => {
    assert.equal(options.redirect, "error");
    if (url.endsWith("/access_tokens")) {
      assert.equal(url, "https://api.github.com/app/installations/123/access_tokens");
      const [header, body, signature] = options.headers.Authorization.slice(7).split(".");
      assert.equal(verify("RSA-SHA256", Buffer.from(header + "." + body), publicKey, Buffer.from(signature, "base64url")), true);
      assert.equal(JSON.parse(Buffer.from(body, "base64url")).iss, "client");
      assert.deepEqual(JSON.parse(options.body), { repository_ids: [repo.id], permissions: { issues: access } });
      return Response.json({ token: "temporary", permissions: { issues: access, metadata: "read" } }, { status: 201 });
    }
    assert.equal(options.headers.Authorization, "Bearer temporary");
    if (url.endsWith("/installation/repositories")) return Response.json({
      total_count: count, repositories: [{ id: actual.id, full_name: actual.name, private: actual.private }],
    });
    if (url.endsWith("/installation/token") && options.method === "DELETE") {
      revoked.push(true);
      return new Response(null, { status: 204 });
    }
    assert.equal(url, "https://api.github.com/repos/" + repo.name + "/issues");
    issues.push(JSON.parse(options.body));
    return Response.json({ number: 42 }, { status: 201 });
  };
  return { issues, revoked, client: github(environment, { key: () => privateKey, request }) };
}

test("operator verification requests only read access with publication off and revokes it", async () => {
  const { issues, revoked, client } = provider({ environment: { ...env, REPORT_PUBLISH_ENABLED: "false" }, access: "read" });
  assert.equal(await client.verify(), repo.name);
  await assert.rejects(client.create({}));
  assert.equal(issues.length, 0);
  assert.equal(revoked.length, 1);
});

test("refuse broadened access, visibility changes and unexpected repositories", async () => {
  for (const scope of [{ count: 2 }, { actual: target("production") }, { actual: { ...repo, private: false } },
    { actual: { ...repo, id: repo.id + 1 } }]) {
    const { issues, revoked, client } = provider(scope);
    await assert.rejects(client.create({}), /scope/);
    assert.equal(issues.length, 0);
    assert.equal(revoked.length, 1);
  }
  assert.throws(() => target("dev"));
});

async function start(t, environment = env) {
  const db = new DatabaseSync(":memory:");
  const { issues, revoked, client } = provider({ environment });
  const server = createSigner(environment, db, client);
  server.listen(0, "127.0.0.1");
  t.after(() => { server.close(); db.close(); });
  await once(server, "listening");
  const post = (data, secret = key, path = "/issues") => fetch("http://127.0.0.1:" + server.address().port + path,
    { method: "POST", headers: { Authorization: "Bearer " + secret, "Content-Type": "application/json" }, body: JSON.stringify(data) });
  return { issues, revoked, post };
}
const draft = { id: randomUUID(), title: "Refresh @someone", body: "Backticks ``` #35", area: "UI", frequency: "Once", diagnostics: "" };

test("no generic signing, token, repository selection, custom labels or unauthenticated requests", async t => {
  const { issues, post } = await start(t);
  assert.equal((await post(draft, "b".repeat(64))).status, 403);
  for (const path of ["/token", "/sign", "/issues?repo=other"]) assert.equal((await post(draft, key, path)).status, 404);
  for (const field of ["repo", "environment", "labels", "files", "token", "assignees"])
    assert.equal((await post({ ...draft, [field]: "other" })).status, 400);
  assert.equal((await post({ ...draft, diagnostics: "outside" })).status, 400);
  assert.equal(issues.length, 0);
});

test("disabled signer cannot publish even with valid caller credentials", async t => {
  const { issues, post } = await start(t, { ...env, REPORT_PUBLISH_ENABLED: "false" });
  assert.equal((await post(draft)).status, 403);
  assert.equal(issues.length, 0);
});

test("create-only requests return just an issue number, deduplicate and have independent limits", async t => {
  const { issues, post, revoked } = await start(t);
  for (let i = 0; i < 2; i++) assert.deepEqual(await (await post(draft)).json(), { number: 42 });
  assert.equal(issues.length, 1);
  assert.equal(revoked.length, 1);
  assert.doesNotMatch(JSON.stringify(issues[0]), /@someone|``` #35|temporary/);
  assert.deepEqual(issues[0].labels, ["user-report", "needs-triage"]);
  for (let i = 1; i <= 10; i++) {
    assert.equal((await post({ ...draft, id: randomUUID() })).status, i === 10 ? 429 : 201);
  }
});

test("only production can include a pinned download link alongside inline diagnostics", async t => {
  const mediaToken = "a".repeat(43);
  const staging = await start(t);
  assert.equal((await staging.post({ ...draft, mediaToken })).status, 400);
  const production = await start(t, { ...env, RAILWAY_ENVIRONMENT_NAME: "production" });
  for (const bad of ["https://example.test", mediaToken + "/1", "", null, [mediaToken]])
    assert.equal((await production.post({ ...draft, mediaToken: bad })).status, 400);
  const diagnostics = "\n\n<details>\n<summary>App diagnostics</summary>\n\n~~~text\nTwidget 1.4.0 (play) · Android API 36\n~~~\n\n</details>";
  assert.equal((await production.post({ ...draft, diagnostics, mediaToken })).status, 201);
  assert.equal(production.issues.length, 1);
  const { body } = production.issues[0];
  assert.ok(body.includes(diagnostics));
  assert.ok(body.includes("[Download attached media](https://twidget-bridge-production.up.railway.app/problem-reports/media/" + mediaToken + ")"));
  assert.doesNotMatch(body, /app-logs.txt|Linear/);
});
