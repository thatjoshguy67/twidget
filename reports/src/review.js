// Accessible only via the service shell. There are no HTTP admin routes.
import { signerStatus } from "./github-app.js";
import { configure } from "./config.js";
import { classify, pause } from "./moderation.js";
import { publish } from "./problem-reports.js";

process.umask(0o077);
const config = configure(process.env);
const { db } = config;
const [action, id] = process.argv.slice(2);
try {
  switch (action) {
    case "pause": pause(db, "manual_pause"); break;
    case "resume": db.del("paused"); break;
    case "signer":
      console.log({ signerPublishing: await signerStatus(process.env) });
      break;
    case "status":
      console.log({ paused: db.get("paused") || false, publishingConfigured: Boolean(config.createIssue),
        pendingProjects: config.projects?.count() ?? "disabled" });
      break;
    case "list":
      console.table(db.db.prepare("SELECT id,reason,datetime(expires,'unixepoch') AS expires FROM review").all());
      break;
    case "show": {
      const { files, mediaToken, ...report } = db.read(id);
      console.log(JSON.stringify({ ...report, files: files.map(f => [f.filename, f.bytes.length, f.publicMedia ? "public after approval" : "private"]) }, null, 2));
      break;
    }
    case "file": {
      // Explicit operator export over SSH. Avoid emitting binary data on a terminal.
      const index = Number(process.argv[4]);
      if (process.stdout.isTTY || !Number.isInteger(index)) throw new Error("Use a private file");
      process.stdout.write(db.read(id).files[index].bytes);
      break;
    }
    case "reject":
      db.atomic(() => {
        if (db.get("busy:" + id)) throw new Error("Busy");
        db.read(id);
        db.remove(id);
      });
      break;
    case "approve": {
      if (db.get("result:" + id)?.match(/^(GH|DEBUG)-/)) throw new Error("Already published");
      const report = db.read(id);
      if (classify(report) === "sensitive") throw new Error("Sensitive report");
      console.log(await publish(report, config));
      break;
    }
    default: throw new Error("Invalid command");
  }
} catch {
  console.error("Review action failed. Check the ID, publication settings and sensitivity flags.");
  process.exitCode = 1;
} finally { db.db.close(); }
