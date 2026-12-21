import { day, hash, rateLimit } from "./ledger.js";

// A mapping exists only after an approved production issue has a valid receipt.
// Neither a report ID nor a file index can be used to retrieve a private file.
export function mountPublicMedia(app, db) {
  app.get("/problem-reports/media/:token", rateLimit(db, "download", 30), (req, res) => {
    res.set("Cache-Control", "no-store");
    const { token } = req.params;
    if (!/^[A-Za-z0-9_-]{43}$/.test(token) || db.get("paused")) return res.sendStatus(404);
    const id = db.get("download:" + hash(token));
    if (!id || !db.get("result:" + id)?.startsWith("GH-")) return res.sendStatus(404);
    if (!db.limit("downloads", 500, day)) return res.sendStatus(429);
    let report;
    try { report = db.read(id); }
    catch { return res.sendStatus(404); }
    const file = report.files.find(f => f.publicMedia === true);
    if (report.mediaToken !== token || !file) return res.sendStatus(404);
    res.set({
      "Content-Type": file.contentType,
      "Content-Disposition": 'attachment; filename="' + file.filename + '"',
      "X-Content-Type-Options": "nosniff",
      "Content-Security-Policy": "default-src 'none'; sandbox",
    }).end(file.bytes);
  });
}
