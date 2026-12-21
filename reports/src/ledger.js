import { DatabaseSync } from "node:sqlite";
import { createHash, createCipheriv, createDecipheriv, randomBytes } from "node:crypto";
import ipaddr from "ipaddr.js";

export const hour = 3600, day = 24 * hour;
export const hash = value => createHash("sha256").update(value).digest("hex");
export function network(req) {
  const ip = ipaddr.process(req.ip);
  // Treat temporary IPv6 addresses on the same /64 as one source.
  return hash(ip.kind() === "ipv6" ? ip.parts.slice(0, 4).join(":") : ip.toString());
}

// One service on one persistent volume. BEGIN IMMEDIATE also serializes the
// operator CLI with HTTP workers. Never hold a transaction across a network call.
export class Ledger {
  constructor(path, key, clock = () => Math.floor(Date.now() / 1000)) {
    if (key.length !== 32) throw new Error("Invalid review encryption key");
    this.key = key;
    this.now = clock;
    this.db = new DatabaseSync(path);
    this.db.exec(`
      PRAGMA busy_timeout=5000;
      PRAGMA secure_delete=ON;
      CREATE TABLE IF NOT EXISTS kv (id TEXT PRIMARY KEY, value TEXT NOT NULL, expires INTEGER NOT NULL);
      CREATE INDEX IF NOT EXISTS expiry ON kv(expires);
      CREATE TABLE IF NOT EXISTS events (bucket TEXT NOT NULL, at INTEGER NOT NULL, cost INTEGER NOT NULL);
      CREATE INDEX IF NOT EXISTS usage ON events(bucket, at);
      CREATE TABLE IF NOT EXISTS review (id TEXT PRIMARY KEY, reason TEXT, expires INTEGER, payload BLOB);
    `);
    this.purge();
  }
  purge() {
    this.db.prepare("DELETE FROM kv WHERE expires <= ?").run(this.now());
    this.db.prepare("DELETE FROM events WHERE at <= ?").run(this.now() - day);
    this.db.prepare("DELETE FROM review WHERE expires <= ?").run(this.now());
  }
  atomic(fn) {
    this.db.exec("BEGIN IMMEDIATE");
    try {
      const result = fn();
      this.db.exec("COMMIT");
      return result;
    } catch (e) {
      this.db.exec("ROLLBACK");
      throw e;
    }
  }
  get(id) {
    return this.db.prepare("SELECT value FROM kv WHERE id=? AND expires>?").get(id, this.now())?.value;
  }
  getDel(id) {
    return this.db.prepare("DELETE FROM kv WHERE id=? AND expires>? RETURNING value").get(id, this.now())?.value;
  }
  set(id, value, { EX, NX = false }) {
    const result = this.db.prepare(`INSERT INTO kv VALUES (?,?,?) ON CONFLICT(id)
      DO UPDATE SET value=excluded.value, expires=excluded.expires WHERE ?=0 OR expires<=?`)
      .run(id, value, this.now() + EX, Number(NX), this.now());
    return result.changes ? "OK" : null;
  }
  del(id) { this.db.prepare("DELETE FROM kv WHERE id=?").run(id); }
  used(bucket, window) {
    return this.db.prepare("SELECT sum(cost) AS n FROM events WHERE bucket=? AND at>?")
      .get(bucket, this.now() - window).n || 0;
  }
  charge(bucket, cost = 1) {
    this.db.prepare("INSERT INTO events VALUES (?,?,?)").run(bucket, this.now(), cost);
  }
  limit(bucket, count, window = hour) {
    return this.atomic(() => {
      if (this.used(bucket, window) >= count) return false;
      this.charge(bucket);
      return true;
    });
  }
  hold(report, reason) {
    const iv = randomBytes(12);
    const cipher = createCipheriv("aes-256-gcm", this.key, iv);
    cipher.setAAD(Buffer.from(report.id));
    const files = report.files.map(f => ({ ...f, bytes: f.bytes.toString("base64") }));
    const data = cipher.update(JSON.stringify({ ...report, files }));
    const payload = Buffer.concat([iv, data, cipher.final(), cipher.getAuthTag()]);
    this.db.prepare("INSERT INTO review VALUES (?,?,?,?)").run(report.id, reason, this.now() + 7 * day, payload);
  }
  markPublished(report, reference) {
    const row = this.db.prepare("UPDATE review SET reason=? WHERE id=? AND expires>? RETURNING expires")
      .get(reference, report.id, this.now());
    if (row && report.mediaToken && reference.startsWith("GH-"))
      this.set("download:" + hash(report.mediaToken), report.id, { EX: row.expires - this.now() });
  }
  read(id) {
    const row = this.db.prepare("SELECT payload FROM review WHERE id=? AND expires>?").get(id, this.now());
    if (!row) throw new Error("Unknown review");
    const data = Buffer.from(row.payload);
    const cipher = createDecipheriv("aes-256-gcm", this.key, data.subarray(0, 12));
    cipher.setAAD(Buffer.from(id));
    cipher.setAuthTag(data.subarray(-16));
    const report = JSON.parse(Buffer.concat([cipher.update(data.subarray(12, -16)), cipher.final()]));
    for (const f of report.files) f.bytes = Buffer.from(f.bytes, "base64");
    return report;
  }
  remove(id) { this.db.prepare("DELETE FROM review WHERE id=?").run(id); }
}

export function rateLimit(db, action, max) {
  return (req, res, next) => {
    try {
      if (!db.limit(action + ":" + network(req), max)) return res.sendStatus(429);
    } catch { return res.sendStatus(503); }
    next();
  };
}
