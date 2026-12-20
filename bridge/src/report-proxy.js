// The bridge cannot choose the repository, publish issues, or access moderation.
// Forward just the public submission protocol over Railway's private network.
export function mountReportProxy(app, request = fetch) {
  for (const suffix of ["", "/challenge", "/authorize"]) {
    const path = "/problem-reports" + suffix;
    app.post(path, async (req, res) => {
      const headers = { "x-forwarded-for": req.ip, "content-type": req.get("content-type") || "" };
      if (req.get("content-encoding")) return res.sendStatus(415);
      if (!suffix && req.get("authorization")) headers.authorization = req.get("authorization");
      try {
        const response = await request("http://twidget-reports.railway.internal:8080" + path, {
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
}
