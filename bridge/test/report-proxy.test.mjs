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

test("media downloads are production-only and forward no browser credentials or arbitrary content", async t => {
  const token = "a".repeat(43);
  const calls = [];
  let filename = "media.png";
  async function serverFor(environment) {
    const app = express();
    mountReportProxy(app, async (url, options) => {
      calls.push({ url, options });
      return new Response("bytes", { headers: {
        "content-type": "text/html", "set-cookie": "private=value",
        "content-disposition": 'attachment; filename="' + filename + '"',
      } });
    }, environment);
    const server = app.listen(0, "127.0.0.1");
    t.after(() => server.close());
    await once(server, "listening");
    return "http://127.0.0.1:" + server.address().port + "/problem-reports/media/";
  }
  const staging = await serverFor("staging"), production = await serverFor("production");
  assert.equal((await fetch(staging + token)).status, 404);
  assert.equal((await fetch(production + "bad")).status, 404);
  assert.equal(calls.length, 0);
  const response = await fetch(production + token + "?file=bug", { headers: { authorization: "secret", cookie: "secret" } });
  assert.equal(await response.text(), "bytes");
  assert.equal(response.headers.get("content-type"), "application/octet-stream");
  assert.equal(response.headers.get("content-disposition"), 'attachment; filename="media.png"');
  assert.equal(response.headers.get("set-cookie"), null);
  assert.equal(response.headers.get("x-content-type-options"), "nosniff");
  assert.equal(response.headers.get("cache-control"), "no-store");
  assert.equal(calls[0].url, "http://twidget-reports.railway.internal:8080/problem-reports/media/" + token);
  assert.deepEqual(calls[0].options.headers, { "x-forwarded-for": "127.0.0.1" });
  assert.equal(calls[0].options.redirect, "error");
  filename = "bug-report.txt";
  assert.equal((await fetch(production + token)).status, 404);
});
