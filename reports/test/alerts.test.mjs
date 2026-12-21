import test from "node:test";
import assert from "node:assert/strict";
import { createAlerts, testEmail } from "../src/alerts.js";
import { Ledger } from "../src/ledger.js";

const production = { RAILWAY_ENVIRONMENT_NAME: "production" };
const email = { ...production, REPORT_RESEND_API_KEY: "re_synthetic_only",
  REPORT_ALERT_FROM: "alerts@notify.example.org", REPORT_ALERT_TO: "me+alerts@example.org" };
const hook = { REPORT_ALERT_WEBHOOK: "https://example.org/hook" };

function setup(t, env = email, respond = () => Response.json({ id: "accepted" })) {
  let now = 1;
  const db = new Ledger(":memory:", Buffer.alloc(32), () => now);
  t.after(() => db.db.close());
  const calls = [], waits = [], errors = [];
  t.mock.method(console, "error", (...args) => errors.push(args.join(" ")));
  const alert = createAlerts(env, db, async (url, options) => {
    calls.push({ url: String(url), ...options });
    return respond(calls.length);
  }, async ms => waits.push(ms));
  return { alert, calls, waits, errors, advance: seconds => { now += seconds; } };
}

test("production requires one complete destination with one fixed recipient", () => {
  for (const settings of [{}, { ...email, REPORT_ALERT_FROM: "" }, { ...email, REPORT_ALERT_TO: undefined },
    { ...email, REPORT_RESEND_API_KEY: "" }, { ...email, ...hook }, { REPORT_ALERT_WEBHOOK: "http://example.org" },
    { ...email, REPORT_ALERT_TO: "a@example.org,b@example.org" },
    { ...email, REPORT_ALERT_FROM: "a@example.org\nBcc: b@example.org" }]) {
    assert.throws(() => createAlerts({ ...production, ...settings }, {}));
  }
});

test("each known event has a fixed email and an independent 15 minute cooldown", async t => {
  const { alert, calls, advance, errors } = setup(t);
  const events = ["review_requested", "intake_limit", "volume_spike", "manual_pause",
    "delivery_failed", "project_route_delayed", "project_route_conflict", "project_route_expired"];
  for (const event of events) {
    await alert(event);
    await alert(event);
  }
  await alert("private user text");
  await alert("constructor");
  advance(899);
  await alert("volume_spike");
  assert.equal(calls.length, events.length);
  assert.equal(new Set(calls.map(c => JSON.parse(c.body).subject)).size, events.length);
  for (const call of calls) {
    assert.equal(call.url, "https://api.resend.com/emails");
    assert.equal(call.method, "POST");
    assert.equal(call.redirect, "error");
    assert.equal(call.headers.Authorization, "Bearer " + email.REPORT_RESEND_API_KEY);
    assert.ok(call.headers["Idempotency-Key"]);
    const body = JSON.parse(call.body);
    assert.deepEqual(Object.keys(body).sort(), ["from", "subject", "text", "to"]);
    assert.deepEqual(body.to, [email.REPORT_ALERT_TO]);
    assert.equal(body.from, "Twidget Alerts <alerts@notify.example.org>");
    assert.ok(body.subject.startsWith("[Twidget production] "));
    assert.doesNotMatch(call.body, /private user text|re_synthetic_only/);
  }
  advance(1);
  await alert("volume_spike");
  assert.equal(calls.length, events.length + 1);
  assert.deepEqual(errors, []);
});

test("temporary failures retry once with the same Resend idempotency key", async t => {
  const { alert, calls, waits, errors } = setup(t, email, n => {
    if (n === 1) throw new Error("private failure");
    return new Response(null, { status: n === 3 ? 429 : n > 4 ? 503 : 200 });
  });
  for (const event of ["volume_spike", "delivery_failed", "manual_pause"]) await alert(event);
  assert.equal(calls.length, 6);
  assert.deepEqual(waits, [2000, 2000, 2000]);
  for (const n of [0, 2, 4]) {
    assert.equal(calls[n].headers["Idempotency-Key"], calls[n + 1].headers["Idempotency-Key"]);
    assert.equal(calls[n].body, calls[n + 1].body);
  }
  assert.notEqual(calls[0].headers["Idempotency-Key"], calls[2].headers["Idempotency-Key"]);
  assert.deepEqual(errors, ["Alert email delivery failed"]);
});

test("permanent rejection does not retry or log provider details", async t => {
  const { alert, calls, errors } = setup(t, email, () => new Response("private details", { status: 403 }));
  await alert("review_requested");
  assert.equal(calls.length, 1);
  assert.deepEqual(errors, ["Alert email delivery failed"]);
});

test("existing webhooks retain their payload and staging can still run without a destination", async t => {
  const { alert, calls } = setup(t, { ...production, ...hook });
  await alert("delivery_failed");
  assert.equal(calls[0].url, hook.REPORT_ALERT_WEBHOOK);
  assert.deepEqual(JSON.parse(calls[0].body), { text: "Twidget feedback production delivery_failed" });
  assert.equal(calls[0].headers.Authorization, undefined);
  const staging = setup(t, { RAILWAY_ENVIRONMENT_NAME: "staging" });
  await staging.alert("delivery_failed");
  assert.equal(staging.calls.length, 0);
});

test("the operator can test email independently of intake and publishing", async () => {
  const accepted = await testEmail(email, async (url, options) => {
    assert.equal(url, "https://api.resend.com/emails");
    assert.equal(JSON.parse(options.body).subject, "[Twidget production] Email alert test");
    return Response.json({ id: "accepted" });
  });
  assert.equal(accepted, true);
});
