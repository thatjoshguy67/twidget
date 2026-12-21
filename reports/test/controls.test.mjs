import test from "node:test";
import assert from "node:assert/strict";
import { issuePublisher, signerStatus } from "../src/github-app.js";
import { Ledger, network, hour, day } from "../src/ledger.js";
import { admit, reservePublication } from "../src/moderation.js";

function ledger(t) {
  let now = 1;
  const db = new Ledger(":memory:", Buffer.alloc(32), () => now);
  t.after(() => db.db.close());
  db.advance = delta => { now += delta; };
  return db;
}
function intake(db, n, ip = n, size = 0) {
  return admit(db, { id: String(n), area: "UI", title: "Title", body: String(n), files: size ? [{ bytes: { length: size } }] : [] }, n, ip, true);
}

test("rolling IP and global caps work across hour and day boundaries", t => {
  const db = ledger(t);
  assert.equal(network({ ip: "2001:db8::1" }), network({ ip: "2001:db8::f" }));
  assert.equal(network({ ip: "::ffff:192.0.2.1" }), network({ ip: "192.0.2.1" }));
  for (let i = 0; i < 50; i++) {
    if (i && i % 10 === 0) {
      assert.equal(intake(db, i).error, 429);
      db.advance(hour);
    }
    assert.equal(intake(db, i, i < 5 ? "shared" : i).error, undefined);
    if (i === 4) assert.equal(intake(db, 5, "shared").error, 429);
    db.advance(61);
  }
  db.advance(hour);
  assert.equal(intake(db, 50).error, 429);
  db.advance(day);
  assert.equal(intake(db, 50).error, undefined);
});

test("attachment budgets, burst pause, and publication limits are independent", t => {
  const db = ledger(t);
  assert.deepEqual(intake(db, 1, 1, 80 * 1024 * 1024), {});
  assert.equal(intake(db, 2, 2, 1).error, 429);
  for (let i = 0; i < 10; i++) reservePublication(db, String(i));
  assert.throws(() => reservePublication(db, "eleven"));
  for (let i = 2; i <= 4; i++) intake(db, i);
  assert.equal(intake(db, 5).alert, "volume_spike");
  db.advance(day);
  assert.throws(() => reservePublication(db, "another"));
});

test("private client cannot forward attachments or choose an environment", async () => {
  const env = { RAILWAY_ENVIRONMENT_NAME: "staging", REPORT_SIGNER_KEY: "c".repeat(64), REPORT_PUBLISH_ENABLED: "true" };
  const create = issuePublisher(env, async (url, options) => {
    assert.equal(url, "http://twidget-report-signer.railway.internal:8080/issues");
    assert.equal(options.redirect, "error");
    assert.equal(options.headers.Authorization, "Bearer " + env.REPORT_SIGNER_KEY);
    assert.deepEqual(JSON.parse(options.body), { title: "public", body: "text" });
    return Response.json({ number: 1 });
  });
  await create({ title: "public", body: "text", files: ["private"], repo: "other" });
  assert.equal(issuePublisher({ REPORT_VAULT_TOKEN: "legacy" }), null);
  assert.throws(() => issuePublisher({ REPORT_PUBLISH_ENABLED: "true" }));
  await assert.rejects(signerStatus(env, async () => Response.json({ repo: "thatjoshguy67/twidget" })));
});

test("identical public reports reuse a receipt across installations without discarding new attachments", async t => {
  const { duplicateKey } = await import("../src/moderation.js");
  const db = ledger(t);
  const report = { id: "different", title: "Test", body: "Refresh", files: [] };
  db.set(duplicateKey(report), "GH-42", { EX: day });
  assert.deepEqual(admit(db, report, "install", "network", true), { reference: "GH-42" });
  report.files.push({ bytes: Buffer.from("attachment") });
  assert.deepEqual(admit(db, report, "install", "network", true), {});
});
