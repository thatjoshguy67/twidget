import assert from "node:assert/strict";
import test from "node:test";
import { once } from "node:events";
import express from "express";
import { mountReportProxy } from "../src/report-proxy.js";

test("proxy has three fixed destinations and forwards only the exact signed upload and client IP", async t => {
  const app = express();
  const seen = [];
  mountReportProxy(app, async (url, options) => {
    const parts = [];
    for await (const part of options.body) parts.push(part);
    seen.push({ url, ...options, bytes: Buffer.concat(parts) });
    return Response.json({ reference: "REVIEW-1" }, { status: 201 });
  });
  const server = app.listen(0, "127.0.0.1");
  t.after(() => server.close());
  await once(server, "listening");
  const base = "http://127.0.0.1:" + server.address().port + "/problem-reports";
  const body = Buffer.from([0, 1, 255, 63]);
  const headers = { "x-forwarded-for": "192.0.2.1", cookie: "secret", authorization: "Bearer proof",
    "content-type": "multipart/form-data; boundary=xx" };
  for (const path of ["", "/challenge", "/authorize"]) {
    const response = await fetch(base + path + "?repo=other", { method: "POST", headers, body });
    assert.equal(response.status, 201);
    const entry = seen.at(-1);
    assert.equal(entry.url, "http://twidget-reports.railway.internal:8080/problem-reports" + path);
    assert.equal(entry.headers["x-forwarded-for"], "127.0.0.1");
    assert.equal(entry.headers.cookie, undefined);
    assert.equal(entry.headers.authorization, path ? undefined : "Bearer proof");
    assert.deepEqual(entry.bytes, body);
  }
  assert.equal((await fetch(base + "/admin", { method: "POST" })).status, 404);
  assert.equal(seen.length, 3);
});
