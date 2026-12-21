import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { once } from "node:events";
import test from "node:test";
import { project, router, team } from "../src/linear.js";
import { createRouter } from "../src/service.js";

const key = "c".repeat(64);
const env = { RAILWAY_ENVIRONMENT_NAME: "staging", LINEAR_API_KEY: "fake",
  REPORT_ROUTER_KEY_SHA256: createHash("sha256").update(key).digest("hex") };
const url = "https://github.com/thatjoshguy67/twidget-reports-staging/issues/2";
const issue = { id: "mirror", team: { id: team }, project: null, labels: { nodes: [{ name: "user-report" }] } };
const node = { issue, url };
function mock(nodes, config = env) {
  const calls = [];
  const route = router(config, async (target, options) => {
    assert.equal(target, "https://api.linear.app/graphql");
    assert.equal(options.headers.Authorization, "fake");
    assert.equal(options.redirect, "error");
    const call = JSON.parse(options.body);
    calls.push(call);
    return Response.json({ data: call.query.startsWith("query") ? { attachmentsForURL: { nodes } } :
      { issueUpdate: { success: true, issue: { ...issue, project: { id: project } } } } });
  });
  return { route, calls };
}

test("only an exact native mirror gets a project-only update", async () => {
  const { route, calls } = mock([node]);
  assert.equal(await route(2), "assigned");
  assert.deepEqual(calls[0].variables, { url });
  assert.deepEqual(calls[1].variables, { id: "mirror", project });
  assert.match(calls[1].query, /input: \{ projectId: \$project \}/);
  const release = mock([node], { ...env, RAILWAY_ENVIRONMENT_NAME: "production" });
  assert.equal(await release.route(2), "conflict");
  assert.equal(release.calls[0].variables.url, "https://github.com/thatjoshguy67/twidget/issues/2");
  assert.throws(() => router({ ...env, RAILWAY_ENVIRONMENT_NAME: "preview" }));
  await assert.rejects(route("2/other"));
});

test("never change existing projects, ambiguous mirrors, wrong teams or unrelated issues", async () => {
  for (const [nodes, status] of [
    [[], "waiting"], [[node, node], "conflict"], [[{ ...node, url: url + "0" }], "conflict"],
    [[{ url, issue: { ...issue, team: { id: "other" } } }], "conflict"],
    [[{ url, issue: { ...issue, project: { id: project } } }], "assigned"],
    [[{ url, issue: { ...issue, project: { id: "other" } } }], "conflict"],
    [[{ url, issue: { ...issue, labels: { nodes: [] } } }], "waiting"],
  ]) {
    const { calls, route } = mock(nodes);
    assert.equal(await route(2), status);
    assert.equal(calls.length, 1);
  }
});

test("private endpoint accepts only an authenticated number and never echoes errors", async t => {
  const server = createRouter(env, async n => {
    if (n === 4) throw new Error("private error");
    return n === 1 ? "assigned" : n === 2 ? "waiting" : "conflict";
  });
  server.listen(0, "127.0.0.1");
  t.after(() => server.close());
  await once(server, "listening");
  const post = (path, auth = key, body) => fetch("http://127.0.0.1:" + server.address().port + "/issues/" + path,
    { method: "POST", headers: { authorization: "Bearer " + auth }, body });
  assert.equal((await post(1,"b".repeat(64))).status, 403);
  assert.equal((await post("1?project=other")).status, 400);
  assert.equal((await post(1,key,"body")).status, 400);
  for (const [n, code] of [[1,204],[2,202],[3,409],[4,503]]) {
    const r = await post(n);
    assert.equal(r.status, code);
    assert.equal(await r.text(), "");
  }
});
