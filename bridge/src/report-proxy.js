import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";

const service = "http://twidget-reports.railway.internal:8080";

// The bridge cannot choose the repository, publish issues, or access moderation.
// Forward just the public submission protocol over Railway's private network.
export function mountReportProxy(app, request = fetch, environment = process.env.RAILWAY_ENVIRONMENT_NAME) {
  for (const suffix of ["", "/challenge", "/authorize"]) {
    const path = "/problem-reports" + suffix;
    app.post(path, async (req, res) => {
      const headers = { "x-forwarded-for": req.ip, "content-type": req.get("content-type") || "" };
      if (req.get("content-encoding")) return res.sendStatus(415);
      if (!suffix && req.get("authorization")) headers.authorization = req.get("authorization");
      try {
        const response = await request(service + path, {
          method: "POST", headers, redirect: "error", body: req, duplex: "half",
          signal: AbortSignal.timeout(75_000),
        });
        const wait = response.headers.get("retry-after");
        if (wait) res.set("Retry-After", wait);
        if (!response.ok) {
          await response.body?.cancel();
          return res.sendStatus(response.status);
        }
        res.status(response.status).json(await response.json());
      } catch { res.sendStatus(503); }
    });
  }

  if (environment !== "production") return;
  app.get("/problem-reports/media/:token", async (req, res) => {
    res.set("Cache-Control", "no-store");
    const { token } = req.params;
    if (!/^[a-zA-Z0-9_-]{43}$/.test(token)) return res.sendStatus(404);
    try {
      const response = await request(service + "/problem-reports/media/" + token, {
        headers: { "x-forwarded-for": req.ip }, redirect: "error", signal: AbortSignal.timeout(30_000),
      });
      const filename = response.headers.get("content-disposition") || "";
      if (response.status !== 200 || !/^attachment; filename="media\.(png|jpg|gif|webp|mp4|webm)"$/.test(filename)) {
        await response.body?.cancel();
        return res.sendStatus(response.status === 429 ? 429 : 404);
      }
      res.set({
        "Content-Type": "application/octet-stream",
        "Content-Disposition": filename,
        "Content-Security-Policy": "default-src 'none'; sandbox",
        "X-Content-Type-Options": "nosniff",
        "X-Robots-Tag": "noindex, nofollow",
      });
      await pipeline(Readable.fromWeb(response.body), res);
    } catch {
      if (!res.headersSent && !res.destroyed) res.sendStatus(503);
    }
  });
}
