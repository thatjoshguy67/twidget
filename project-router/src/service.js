import { createHash, timingSafeEqual } from "node:crypto";
import { createServer } from "node:http";
import { router } from "./linear.js";

export function createRouter(env, route = router(env)) {
  if (!/^[a-f0-9]{64}$/.test(env.REPORT_ROUTER_KEY_SHA256)) throw new Error("Invalid caller configuration");
  const credential = Buffer.from(env.REPORT_ROUTER_KEY_SHA256, "hex");
  let active = false;
  const server = createServer(async (req, res) => {
    const finish = code => res.writeHead(code, { "Cache-Control": "no-store" }).end();
    const auth = /^Bearer ([a-f0-9]{64})$/.exec(req.headers.authorization || "");
    if (!auth || !timingSafeEqual(createHash("sha256").update(auth[1]).digest(), credential)) return finish(403);
    const match = /^\/issues\/([1-9][0-9]{0,11})$/.exec(req.url);
    if (req.method !== "POST" || !match || req.headers["transfer-encoding"] || Number(req.headers["content-length"] || 0))
      return finish(400);
    if (active) return finish(429);
    active = true;
    try {
      const result = await route(Number(match[1]));
      finish(result === "assigned" ? 204 : result === "waiting" ? 202 : 409);
    } catch {
      // Never expose Linear errors, issue contents or credentials.
      finish(503);
    } finally { active = false; }
  });
  server.requestTimeout = 10000;
  server.headersTimeout = 5000;
  return server;
}
