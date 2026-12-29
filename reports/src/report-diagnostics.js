// Render from the versioned Android schema. Never forward raw JSON, exception
// messages, unknown fields, request details or text from legacy file uploads.
const operations = new Map(Object.entries({
  BRIDGE_ANALYTICS: "Server analytics", BRIDGE_ACTIVITY: "Server activity",
  BRIDGE_BACKFILL: "Server backfill", BRIDGE_PROFILE: "Server profile",
  BRIDGE_HISTORY: "Server history", BRIDGE_FOLLOWERS: "Server followers",
  BRIDGE_INSTALLATION: "Server installation", FX_PROFILE: "FxTwitter profile",
  FX_TIMELINE: "FxTwitter timeline", VX_TIMELINE: "vxTwitter timeline", X_PROFILE: "X profile", X_API: "X API",
  TWITTERAPIS_PROFILE: "TwitterAPIs profile", TWITTERAPIS_TIMELINE: "TwitterAPIs timeline",
  TWITTERAPIS_CONVERSATION: "TwitterAPIs conversation", AI_CONTEXT: "AI context",
  GEMINI_BRIEF: "Gemini brief", GEMINI_REVIEW: "Gemini review",
  OPENAI_AUTH: "OpenAI authentication", OPENAI_MODELS: "OpenAI models", OPENAI_GENERATE: "OpenAI generation",
}));
const recovery = new Map(Object.entries({
  BRIDGE_COOLDOWN: "Bridge request skipped during cooldown",
  FOLLOWERS_CACHE: "Top Followers used the last completed ranking",
  BRIEF_RETRY: "Brief retry after transient provider failure",
  BRIEF_COOLDOWN: "Brief provider quota cooldown",
  BRIEF_REPAIR: "Brief validation failed, requested a repair",
  BRIEF_REPAIR_FAILED: "Brief repair still incomplete",
  BRIEF_CLOUD_FAILURE: "Brief cloud request failed",
}));
const events = [
  "START", "WIDGET_REFRESH", "WIDGET_RETRY", "AI_LOCAL_FAILURE", "AI_LOCAL", "AI_CLOUD", "AI_TEMPLATE",
  "REVIEW_START", "REVIEW_SUCCESS", "REVIEW_FAILURE", "REVIEW_UNAVAILABLE", "REVIEW_RETRY",
  "DASHBOARD_OPEN", "BRIEF_OPEN", "REVIEW_OPEN", "IMPORT_OPEN", "IMPORT_FAILED", "IMPORT_COMPLETE",
  "REFRESH_START", "REFRESH_SUCCESS", "REFRESH_FAILED",
];
const reasons = ["LOCAL_ONLY", "MISSING_KEY", "AUTHENTICATION", "QUOTA", "NETWORK", "TIMEOUT", "SERVICE",
  "INVALID_RESPONSE", "ANALYTICS", "POST_UNAVAILABLE", "INVALID_REQUEST", "BLOCKED", "OUTPUT_LIMIT", "UNKNOWN"];
const sites = ["DASHBOARD", "MILESTONE", "COMPARE", "FOLLOWERS", "IMPORT", "BRIEF", "REVIEW", "SIGN_IN",
  "WIDGET", "SERVER", "ACCOUNTS", "SETTINGS", "NOTICES", "UPDATE", "CRASH"];
const exits = ["unknown", "self exit", "signal", "low memory", "crash", "native crash", "ANR",
  "initialization failure", "permission change", "resource usage", "user requested", "user stopped",
  "dependency died", "other", "freezer", "package state change", "package updated"];

function check(condition) {
  if (!condition) throw new Error("invalid_diagnostics");
}
function number(value, min, max) {
  check(Number.isInteger(value) && value >= min && value <= max);
  return value;
}
function choice(value, options) {
  check(options.includes(value));
  return value;
}
function version(value) {
  check(typeof value === "string" && /^\d{1,3}\.\d{1,3}\.\d{1,3}(?:-dev\.\d{8}\.\d{4}|-beta\.\d{1,4})?$/.test(value));
  return value;
}
function flag(value, yes = "yes", no = "no") {
  check(typeof value === "boolean");
  return value ? yes : no;
}
function words(name) {
  return name.toLowerCase().replaceAll("_", " ").replace(/\bai\b/g, "AI");
}

function timeline(entries) {
  check(Array.isArray(entries) && entries.length <= 40);
  const counts = new Map();
  const lines = entries.map(e => {
    const at = number(e.at, 0, 315360000);
    const count = number(e.count, 1, 9999);
    let description;
    if (e.event === "HTTP") {
      const operation = operations.get(e.operation);
      check(operation);
      const status = e.failure == null ? "HTTP " + number(e.status, 100, 599) :
        choice(e.failure, ["TIMEOUT", "DNS", "CONNECTION", "TLS", "INTERRUPTED", "IO"]);
      counts.set(status, (counts.get(status) || 0) + count);
      const limit = status === "HTTP 429" ? " (rate limited)" : "";
      description = operation + " · " + status + limit + " · " +
        (count > 1 ? "max " : "") + number(e.maxMs, 0, 600000) + " ms";
    } else {
      description = recovery.get(e.event) ?? words(choice(e.event, events));
      if (e.event === "BRIDGE_COOLDOWN") {
        check(operations.has(e.operation));
        description += " · " + operations.get(e.operation);
      }
      if (e.reason != null) description += " · " + words(choice(e.reason, reasons));
    }
    if (e.retrySeconds != null) description += " · retry in " + number(e.retrySeconds, 0, 86400) + " s";
    return "+" + at + "s  " + description + (count > 1 ? " ×" + count : "");
  });
  if (counts.size) lines.unshift("Requests: " + [...counts].map(([key, count]) => key + " ×" + count).join(", "));
  return lines;
}

const exceptions = ["IllegalStateException", "IllegalArgumentException", "NullPointerException",
  "IndexOutOfBoundsException", "ArrayIndexOutOfBoundsException", "RuntimeException", "IOException",
  "ClassCastException", "SecurityException", "OutOfMemoryError", "StackOverflowError", "NoSuchMethodError",
  "NoClassDefFoundError", "InflateException", "ResourcesNotFoundException", "SQLiteException",
  "ConcurrentModificationException", "UninitializedPropertyAccessException", "UnsupportedOperationException"];
const appFrame = /^com\.tjg\.twidget\.(analytics|banger|bridge|brief|core|data|env|followers|main|notices|providers|schedule|settings|ui|update|widget)\.[A-Z][a-zA-Z0-9$]{0,79}\.[a-z][a-zA-Z0-9$]{0,59}:\d{1,6}$/;
function safeFrame(value) {
  return typeof value === "string" && (exceptions.includes(value) ||
    (appFrame.test(value) && !/token|password|secret|apiKey|bearer|\d{7}/i.test(value)));
}

export function renderDiagnostics(raw) {
  check(typeof raw === "string" && Buffer.byteLength(raw) <= 16 * 1024);
  const d = JSON.parse(raw);
  check(d?.schema === 1);
  const lines = [
    "Twidget " + version(d.version) + " (" + choice(d.flavor, ["github", "play"]) + ") · Android API " + number(d.api, 21, 99),
    "Window: " + choice(d.window, ["compact", "medium", "expanded"]) + ", " +
      flag(d.landscape, "landscape", "portrait") + ", " + flag(d.dark, "dark", "light") +
      ", font " + choice(d.font, ["small", "default", "enlarged", "large"]),
    "Source: " + choice(d.source, ["Self-hosted", "X API", "TwitterAPIs", "FxTwitter", "Default"]) +
      " · shared history: " + flag(d.sharedHistory),
    "Refresh: " + number(d.refreshMinutes, 0, 10080) + " min · on launch: " + flag(d.onLaunch),
  ];
  const site = typeof d.origin === "string" && d.origin.split(" / ")[0];
  if (sites.includes(site)) lines.push("Reported from: " + words(site));
  if (Array.isArray(d.exits)) {
    lines.push("Recent Android exits: " + d.exits.slice(0, 5).map(n => exits[number(n, 0, 255)] ?? "unknown").join(", "));
  }
  if (d.crashVersion != null) {
    check(Array.isArray(d.trace));
    lines.push("", "Crash in " + version(d.crashVersion), ...d.trace.slice(0, 24).filter(safeFrame));
  }
  const history = timeline(d.events);
  if (history.length) lines.push("", d.crashVersion ? "Before crash (elapsed)" : "Recent events (elapsed)", ...history);
  return "\n\n<details>\n<summary>App diagnostics</summary>\n\n" + "~~~text\n" + lines.join("\n") + "\n~~~\n\n</details>";
}
