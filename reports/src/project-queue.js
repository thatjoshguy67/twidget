import { day, hour } from "./ledger.js";

const endpoint = "http://twidget-project-router.railway.internal:8080/issues/";

// Persist only GitHub numbers. This queue runs independently of report submission
// and is shared with the review CLI, which can publish after human approval.
export function projectQueue(db, key, alert, request = fetch) {
  if (!key) return null;
  if (!/^[0-9a-f]{64}$/.test(key)) throw new Error("Invalid project router configuration");
  db.db.exec(`CREATE TABLE IF NOT EXISTS project_routes (
    number INTEGER PRIMARY KEY, due INTEGER NOT NULL, expires INTEGER NOT NULL, attempts INTEGER NOT NULL
  )`);
  const enqueue = db.db.prepare("INSERT OR IGNORE INTO project_routes VALUES (?,?,?,0)");
  const next = db.db.prepare("SELECT * FROM project_routes WHERE due<=? ORDER BY due,number LIMIT 1");
  const retry = db.db.prepare("UPDATE project_routes SET due=?, attempts=attempts+1 WHERE number=?");
  const remove = db.db.prepare("DELETE FROM project_routes WHERE number=?");
  const purge = db.db.prepare("DELETE FROM project_routes WHERE expires<=?");
  let active = false;

  async function tick() {
    if (active) return;
    active = true;
    try {
      if (purge.run(db.now()).changes) alert("project_route_expired");
      if (db.get("paused")) return;
      const job = next.get(db.now());
      if (!job) return;
      const { number, attempts } = job;
      let status;
      try {
        const result = await request(endpoint + number, {
          method: "POST", headers: { Authorization: "Bearer " + key },
          redirect: "error", signal: AbortSignal.timeout(20_000),
        });
        status = result.status;
        await result.body?.cancel();
      } catch { status = 503; }
      if (status === 204 || status === 409) {
        remove.run(number);
        if (status === 409) alert("project_route_conflict");
        return;
      }
      const delay = Math.min(hour, 10 * 2 ** Math.min(attempts, 9));
      retry.run(db.now() + delay, number);
      if (status !== 202 || attempts >= 5) alert("project_route_delayed");
    } finally { active = false; }
  }
  return {
    add(number) { enqueue.run(number, db.now(), db.now() + 7 * day); },
    count() { return db.db.prepare("SELECT count(*) AS n FROM project_routes").get().n; },
    tick,
  };
}
