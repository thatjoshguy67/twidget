import test from "node:test";
import assert from "node:assert/strict";
import { githubApp } from "../src/github-app.js";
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

test("App issuance requests one repository and verifies the returned private scope", async () => {
  const env = { RAILWAY_ENVIRONMENT_NAME: "staging", REPORT_APP_CLIENT_ID: "client",
    REPORT_APP_INSTALLATION_ID: "123", REPORT_VAULT_SIGN_URL: "https://vault.invalid/v1/transit/sign/test",
    REPORT_VAULT_TOKEN: "vault-only" };
  const repo = "thatjoshguy67/twidget-reports-staging";
  let actual = { full_name: repo, private: true };
  const token = githubApp(env, async (url, options) => {
    assert.equal(options.redirect, "error");
    const body = JSON.parse(options.body);
    if (String(url).includes("vault.invalid")) {
      assert.equal(options.headers["X-Vault-Token"], "vault-only");
      assert.equal(body.signature_algorithm, "pkcs1v15");
      return Response.json({ data: { signature: "vault:v1:YWJj" } });
    }
    assert.equal(url, "https://api.github.com/app/installations/123/access_tokens");
    assert.equal(options.headers["X-Vault-Token"], undefined);
    assert.deepEqual(body, { repositories: ["twidget-reports-staging"], permissions: { issues: "write" } });
    return Response.json({ token: "short-lived", permissions: body.permissions, repositories: [actual] }, { status: 201 });
  });
  assert.equal(await token(), "short-lived");
  actual = { full_name: repo, private: false };
  await assert.rejects(token());
  actual = { full_name: "thatjoshguy67/twidget", private: true };
  await assert.rejects(token());
  assert.equal(githubApp({ REPORT_GITHUB_TOKEN: "obsolete" }), null);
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
