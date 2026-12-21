import { github } from "./github.js";

// Operator command only. Never mint a write token or submit an issue.
try {
  const repo = await github(process.env).verify();
  console.log("Verified read-only access to exactly one repository", repo);
} catch (error) {
  console.error("Verification failed", /^GitHub authorization failed \d+$|^Cannot verify repository access \d+$|^Unexpected (repository scope|permissions)$/.test(error.message)
    ? error.message : "Check the encrypted key, IDs and network.");
  process.exitCode = 1;
}
