import express from "express";
import { configure } from "./config.js";
import { mountProblemReports } from "./problem-reports.js";

process.umask(0o077);
const config = configure(process.env);
const app = express();
app.disable("x-powered-by");
app.set("trust proxy", 1);
if (!mountProblemReports(app, config)) throw new Error("Reporting policy incomplete");
app.get("/health", (_req, res) => res.sendStatus(200));
app.use((_error, _req, res, _next) => res.sendStatus(503));
setInterval(() => config.db.purge(), 60000).unref();
if (config.projects && config.createIssue) {
  setInterval(() => config.projects.tick().catch(() => console.warn("Project queue unavailable")), 5000).unref();
}
const server = app.listen(8080, "::", () => console.log("Private reporting service ready"));
server.requestTimeout = 30000;
server.headersTimeout = 10000;
