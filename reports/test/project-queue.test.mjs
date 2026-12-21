import assert from "node:assert/strict";
import test from "node:test";
import { Ledger, day } from "../src/ledger.js";
import { projectQueue } from "../src/project-queue.js";
import { publish } from "../src/problem-reports.js";

const key = "d".repeat(64);
function testDb(t) {
  let now = 1;
  const db = new Ledger(":memory:", Buffer.alloc(32), () => now);
  t.after(() => db.db.close());
  db.advance = seconds => { now += seconds; };
  return db;
}

test("only a successful issue queues its number, retrying independently without a second publication", async t => {
  const db = testDb(t);
  let posts = 0;
  const attempts = [];
  const request = async (url, options) => {
    attempts.push([url, options.body, options.headers.Authorization]);
    return new Response(null, { status: attempts.length === 1 ? 202 : 204 });
  };
  const projects = projectQueue(db, key, assert.fail, request);
  const config = { db, projects, reportEnvironment: "staging", createIssue: async () => {
    posts++;
    return Response.json({ number: 17 }, { status: 201 });
  } };
  const draft = { id: "fixture", files: [], title: "Private" };
  assert.equal(await publish(draft, config), "DEBUG-17");
  assert.equal(posts, 1);
  assert.equal(projects.count(), 1);
  await projects.tick();
  const restarted = projectQueue(db, key, assert.fail, request);
  await restarted.tick();
  assert.deepEqual(attempts, [["http://twidget-project-router.railway.internal:8080/issues/17", undefined, "Bearer " + key]]);
  db.advance(11);
  await restarted.tick();
  assert.equal(restarted.count(), 0);
  assert.equal(attempts.length, 2);
  assert.equal(posts, 1);
  await assert.rejects(publish({ ...draft, id: "failed" }, { ...config, createIssue: async () => new Response(null, {status:502}) }));
  assert.equal(projects.count(), 0);
});

test("pausing, conflicts, outages and expiry never cause an unbounded retry", async t => {
  const db = testDb(t);
  const alerts = [];
  const q = projectQueue(db, key, event => alerts.push(event), async () => {
    if (alerts.length === 0) return new Response(null, { status: 409 });
    throw new Error("offline");
  });
  assert.equal(projectQueue(db, undefined), null);
  q.add(1);
  q.add(2);
  db.set("paused", "manual", {EX:10});
  await q.tick();
  assert.equal(q.count(), 2);
  db.advance(11);
  await q.tick();
  await q.tick();
  assert.equal(q.count(), 1);
  db.advance(7 * day);
  await q.tick();
  assert.equal(q.count(), 0);
  assert.deepEqual(alerts, ["project_route_conflict", "project_route_delayed", "project_route_expired"]);
});
