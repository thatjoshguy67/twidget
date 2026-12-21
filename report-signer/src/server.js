import { DatabaseSync } from "node:sqlite";
import { createSigner } from "./service.js";
import { loadKey } from "./github.js";

process.umask(0o077);
if (process.env.RAILWAY_VOLUME_MOUNT_PATH !== "/data") throw new Error("Missing signer volume");
if (process.env.REPORT_PUBLISH_ENABLED === "true") loadKey();
const db = new DatabaseSync("/data/limits.sqlite");
createSigner(process.env, db).listen(8080, "::", () => console.log("Private report signer ready"));
