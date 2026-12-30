import { followerEventService } from "./follower-events.js";
import { backfillAnalytics, fetchTimelinePage } from "./analytics-backfill.js";
import { onboardingLookup } from "./onboarding-profile.js";
import { fxProfileUrl, fxUserId } from "./fx-profile.js";
import { AnalyticsArchive } from "./analytics-archive.js";
import { postCounters, dashboardStats } from "./dashboard-stats.js";
import { profileResponse, profileDetails, analyticsResponse } from "./profile-contract.js";
import { normalizeInteractionData, fxInteractionSnapshot } from "./interactions.js";
import { rateLimit, requestToken, tokenMatches, ServiceBusyError, upstreamGate } from "./http-policy.js";
import express from "express";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { Pool } from "pg";
import { createClient as createRedisClient } from "redis";
import { Rettiwt } from "rettiwt-api";
import { ownFxPostEligible, weeklyWinners } from "./post-ranking.js";
import { coachingFields, coachingReplies } from "./post-coaching.js";
import { bangerScore, compareBangers } from "./banger-score.js";
import { prepareAnalyticsImport } from "./analytics-import.js";
import { dailyFollowerReconciliationDue, followerChangesFor, createTopFollowersActivityRecorder, prepareTopFollowersCache, topFollowersScanPlan, topFollowersHeadComplete } from "./top-followers.js";
import { excludedTopFollowersUsernames, assertTopFollowersAllowed } from "./top-followers-policy.js";
import { TopFollowersBudget, TopFollowersBudgetPause } from "./top-followers-budget.js";
import { benchmarkTopFollowersPageSize } from "./top-followers-benchmark.js";
import { TopFollowersPriority } from "./top-followers-priority.js";
import { mountReportProxy } from "./report-proxy.js";
import { mountPrimaryProfileRoutes } from "./primary-profiles.js";
import {
  fetchTwitterApisFollowersPage,
  fetchFxFollowersPage,
  TopFollowersProviderError,
} from "./top-followers-provider.js";
import {
  LocalFixedWindowLimiter,
  LocalHistoryRepository,
  PostgresHistoryRepository,
  RedisFixedWindowLimiter,
  SharedJsonCache,
  mergeSamples,
} from "./infrastructure.js";

const app = express();
const port = envInteger("PORT", 8787, 1, 65535);
const cacheTtlMs = envInteger("CACHE_TTL_SECONDS", 900, 30, 86400) * 1000;
const rateLimitWindowMs = envInteger("RATE_LIMIT_WINDOW_SECONDS", 60, 1, 3600) * 1000;
const rateLimitMax = envInteger("RATE_LIMIT_MAX", 60, 1, 10000);
const expensiveRateLimitMax = envInteger("EXPENSIVE_RATE_LIMIT_MAX", 12, 1, 1000);
const maxTrackedIps = envInteger("RATE_LIMIT_MAX_IPS", 10000, 100, 100000);
const maxCacheEntries = envInteger("MAX_CACHE_ENTRIES", 1000, 10, 100000);
const maxConcurrentUpstream = envInteger("MAX_CONCURRENT_UPSTREAM", 8, 1, 100);
const maxPendingOAuth = envInteger("OAUTH_MAX_PENDING", 1000, 10, 10000);
const maxHistoryDays = envInteger("HISTORY_MAX_DAYS", 400, 7, 3650);
const maxHistoryAccounts = envInteger("HISTORY_MAX_ACCOUNTS", 250, 1, 100000);
const historyRegistrationsPerHour = envInteger("HISTORY_REGISTRATIONS_PER_HOUR", 30, 1, 10000);
const historyRefreshMs = envInteger("HISTORY_REFRESH_MINUTES", 60, 15, 1440) * 60 * 1000;
const historySampleRetentionDays = envInteger("HISTORY_SAMPLE_RETENTION_DAYS", 0, 0, 36500);
const historyInactiveAccountDays = envInteger("HISTORY_INACTIVE_ACCOUNT_DAYS", 0, 0, 36500);
const historyPruneMs = envInteger("HISTORY_PRUNE_HOURS", 24, 1, 168) * 60 * 60 * 1000;
const topFollowersFreshMs = envInteger("TOP_FOLLOWERS_FRESH_HOURS", 24, 1, 168) * 60 * 60 * 1000;
const topFollowersRefreshMs = envInteger("TOP_FOLLOWERS_REFRESH_HOURS", 24, 1, 168) * 60 * 60 * 1000;
const topFollowersFullScanDays = envInteger("TOP_FOLLOWERS_FULL_SCAN_DAYS", 7, 1, 90);
const topFollowersFullScanMs = topFollowersFullScanDays * 24 * 60 * 60 * 1000;
const topFollowersTrackedRefreshMs = envInteger("TOP_FOLLOWERS_TRACKED_REFRESH_HOURS", 168, 1, 2160) * 60 * 60 * 1000;
const topFollowersTrackedFullScanMs = envInteger("TOP_FOLLOWERS_TRACKED_FULL_SCAN_DAYS", 30, 1, 90) * 86400000;
// Daily recent-follower checks are approximate between weekly reconciliations.
const topFollowersHeadCheck = process.env.TOP_FOLLOWERS_HEAD_CHECK !== "0";
const topFollowersHeadRows = envInteger("TOP_FOLLOWERS_HEAD_ROWS", 100, 1, 10000);
const topFollowersOverlapRows = envInteger("TOP_FOLLOWERS_OVERLAP_ROWS", 100, 1, 10000);
const topFollowersActiveDays = envInteger("TOP_FOLLOWERS_ACTIVE_DAYS", 7, 1, 365);
const topFollowersRetentionDays = envInteger("TOP_FOLLOWERS_RETENTION_DAYS", 30, 1, 365);
const topFollowersDailyStarts = envInteger("TOP_FOLLOWERS_DAILY_SCAN_LIMIT", 50, 1, 10000);
const topFollowersDailyStartsPerIp = envInteger("TOP_FOLLOWERS_DAILY_SCAN_LIMIT_PER_IP", 3, 1, 1000);
const topFollowersExcluded = excludedTopFollowersUsernames(process.env.TOP_FOLLOWERS_EXCLUDED_USERNAMES);
const topFollowersMaxConcurrent = envInteger("TOP_FOLLOWERS_MAX_CONCURRENT", 2, 1, 10);
const topFollowersMaxPages = envInteger("TOP_FOLLOWERS_MAX_PAGES", 6250, 1, 6250);
const topFollowersDailyRequests = envInteger("TOP_FOLLOWERS_DAILY_REQUEST_LIMIT", 1250, 0, 1000000);
const topFollowersTrackedDailyRequests = Math.min(topFollowersDailyRequests,
  envInteger("TOP_FOLLOWERS_TRACKED_DAILY_REQUEST_LIMIT", 250, 0, 1000000));
const topFollowersMonthlyRequests = envInteger("TOP_FOLLOWERS_MONTHLY_REQUEST_LIMIT", 37500, 0, 10000000);
const topFollowersBenchmarkUsername = cleanUsername(process.env.TOP_FOLLOWERS_BENCHMARK_USERNAME || "");
const topFollowersBenchmarkRetryId = String(process.env.TOP_FOLLOWERS_BENCHMARK_RETRY_ID || "").slice(0, 80);
let topFollowersBenchmarkResult = null;
let topFollowersBenchmarkRunning = false;
const bangerPagesPerRequest = envInteger("BANGER_PAGES_PER_REQUEST", 5, 1, 20);
const bangerMaxPosts = envInteger("BANGER_MAX_POSTS", 75000, 20, 100000);
const bangerScoringVersion = 4;
// Archive lookups fan one request out into many remote fetches, so self-hosters
// must opt in deliberately. It is unsafe as a public-instance default.
const waybackEnabled = process.env.WAYBACK_BACKFILL === "1";
const waybackMaxSnapshots = envInteger("WAYBACK_MAX_SNAPSHOTS", 12, 1, 50);
const maxWaybackConcurrent = envInteger("WAYBACK_MAX_CONCURRENT", 1, 1, 5);
const bridgeApiToken = String(process.env.BRIDGE_API_TOKEN || "").trim();
const historyAdminToken = String(process.env.HISTORY_ADMIN_TOKEN || "").trim();
const topFollowersPublishToken = bridgeApiToken ||
  String(process.env.TOP_FOLLOWERS_PUBLISH_TOKEN || "").trim();
const xOAuthEnabled = process.env.X_OAUTH_ENABLED === "1";
const publicOfficialApi = process.env.PUBLIC_OFFICIAL_API === "1";
const historyStorePath = process.env.HISTORY_STORE_PATH ||
  (fs.existsSync("/data") ? "/data/twidget-history.json" : path.resolve(process.cwd(), "data", "twidget-history.json"));
const historyBackend = String(process.env.HISTORY_BACKEND || "json").trim().toLowerCase();
const redisUrl = String(process.env.REDIS_URL || "").trim();
const twitterApisApiKey = String(process.env.TWITTERAPIS_API_KEY || "").trim();
const topFollowersProvider = String(process.env.TOP_FOLLOWERS_PROVIDER || "fxtwitter").trim().toLowerCase();
if (!["fxtwitter", "twitterapis"].includes(topFollowersProvider)) throw new Error("invalid_top_followers_provider");
const dailyFxReconciliation = topFollowersProvider === "fxtwitter" && process.env.FX_FOLLOWERS_DAILY_RECONCILIATION !== "0";
const topFollowersConfigured = topFollowersProvider === "fxtwitter" || Boolean(twitterApisApiKey);
const fxApiBaseUrl = String(process.env.FXTWITTER_BASE_URL || "https://api.fxtwitter.com").trim();
const fxFollowersEndpoint = String(process.env.FXTWITTER_FOLLOWERS_ENDPOINT || "https://api.fxtwitter.com/2/profile").trim();
const twitterApisFollowersEndpoint = String(process.env.TWITTERAPIS_FOLLOWERS_ENDPOINT ||
  "https://api.twitterapis.com/twitter/user/followers_v2").trim();

const redisClient = await connectRedis(redisUrl);
const cache = new SharedJsonCache({ client: redisClient, prefix: "twidget:profile:v2", maxEntries: maxCacheEntries });
const analyticsCache = new SharedJsonCache({ client: redisClient, prefix: "twidget:analytics:v5", maxEntries: maxCacheEntries });
const requestLimiter = redisClient
  ? new RedisFixedWindowLimiter({ client: redisClient, prefix: "twidget:rate:all", windowMs: rateLimitWindowMs })
  : new LocalFixedWindowLimiter({ windowMs: rateLimitWindowMs, maxKeys: maxTrackedIps });
const expensiveLimiter = redisClient
  ? new RedisFixedWindowLimiter({ client: redisClient, prefix: "twidget:rate:expensive", windowMs: rateLimitWindowMs })
  : new LocalFixedWindowLimiter({ windowMs: rateLimitWindowMs, maxKeys: maxTrackedIps });
const historyRegistrationLimiter = redisClient
  ? new RedisFixedWindowLimiter({ client: redisClient, prefix: "twidget:rate:history-registration", windowMs: 60 * 60 * 1000 })
  : new LocalFixedWindowLimiter({ windowMs: 60 * 60 * 1000, maxKeys: 1 });
const topFollowersDailyLimiter = redisClient
  ? new RedisFixedWindowLimiter({ client: redisClient, prefix: "twidget:rate:top-followers-daily", windowMs: 24 * 60 * 60 * 1000 })
  : new LocalFixedWindowLimiter({ windowMs: 24 * 60 * 60 * 1000, maxKeys: 1 });
const topFollowersPerIpDailyLimiter = redisClient
  ? new RedisFixedWindowLimiter({ client: redisClient, prefix: "twidget:rate:top-followers-ip-daily", windowMs: 24 * 60 * 60 * 1000 })
  : new LocalFixedWindowLimiter({ windowMs: 24 * 60 * 60 * 1000, maxKeys: maxTrackedIps });
const onboardingDailyLimit = envInteger("ONBOARDING_TWITTERAPIS_DAILY_LIMIT", 100, 0, 100000);
const onboardingSuggestions = (process.env.ONBOARDING_X_SUGGESTIONS ??
  (process.env.RAILWAY_ENVIRONMENT_NAME === "staging" ? "1" : "0")) === "1";
const onboardingBudget = redisClient
  ? new RedisFixedWindowLimiter({ client: redisClient, prefix: "twidget:rate:onboarding-paid", windowMs: 86400000 })
  : new LocalFixedWindowLimiter({ windowMs: 86400000, maxKeys: 1 });
const lookupOnboardingProfile = onboardingLookup({
  fxBaseUrl: fxApiBaseUrl,
  apiKey: onboardingDailyLimit ? twitterApisApiKey : "",
  reservePaid: async () => (await onboardingBudget.take("global")).count <= onboardingDailyLimit,
  onFailure: outcomes => console.warn("Account lookup failed", JSON.stringify(outcomes)),
});
const historyRepository = await createHistoryRepository();
const followerContext = followerEventService(historyRepository);
const analyticsArchive = new AnalyticsArchive(historyRepository, { maxAccounts: maxHistoryAccounts });
await analyticsArchive.initialize();
const topFollowersPriority = new TopFollowersPriority({
  repository: historyRepository, primaryRefreshMs: topFollowersRefreshMs, primaryFullScanMs: topFollowersFullScanMs,
  trackedRefreshMs: topFollowersTrackedRefreshMs, trackedFullScanMs: topFollowersTrackedFullScanMs,
});
await topFollowersPriority.refresh();
const topFollowersBudget = new TopFollowersBudget({
  pool: historyRepository.pool,
  filePath: topFollowersProvider === "twitterapis" ? `${historyStorePath}.top-followers-budget.json` : `${historyStorePath}.fx-followers-budget.json`,
  provider: topFollowersProvider,
  dailyLimit: topFollowersDailyRequests,
  monthlyLimit: topFollowersMonthlyRequests,
  trackedDailyLimit: topFollowersTrackedDailyRequests,
});
await topFollowersBudget.initialize();
// Cancel persisted test scans even when the shared allowance is already spent.
for (const key of topFollowersExcluded) {
  const scan = await historyRepository.getTopFollowersScan(key);
  if (scan?.status === "running") {
    await historyRepository.failTopFollowersScan(key, scan.scanId, "top_followers_account_excluded");
  }
}
for (const key of await historyRepository.listAccounts()) {
  const scan = await historyRepository.getTopFollowersScan(key);
  if (scan?.status === "running" && (scan.provider || "twitterapis") !== topFollowersProvider) {
    await historyRepository.failTopFollowersScan(key, scan.scanId, "provider_changed");
  }
}
const recordTopFollowersActivity = createTopFollowersActivityRecorder(historyRepository);
const oauthStates = new Map();
const oauthSessions = new Map();
const profileInFlight = new Map();
const bangerInFlight = new Map();
const topFollowersJobs = new Map();
const topFollowersQueue = new Map();
const analyticsObservations = new Map();
const activeJobLocks = new Set();
const backgroundJobs = new Set();
const shutdownSignal = new AbortController();
let shuttingDown = false;
let topFollowersActive = 0;
const withUpstreamSlot = upstreamGate(maxConcurrentUpstream);

// Remove retired graph samples without dropping any other account state.
await pruneStoredHistory();
let purgedGraphSamples = 0;
for (const key of await historyRepository.listAccounts()) {
  purgedGraphSamples += await historyRepository.purgeLegacyGraphSamples(key);
}
if (purgedGraphSamples) console.log(`Purged ${purgedGraphSamples} legacy graph samples`);

app.disable("x-powered-by");
// Railway puts one proxy in front of the service. Self-hosters with a different
// topology must set the exact hop count; Express warns against blanket `true`.
app.set("trust proxy", envInteger("TRUST_PROXY_HOPS", 1, 0, 10));

app.use((req, res, next) => {
  res.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
  res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
  res.setHeader("Cross-Origin-Resource-Policy", "cross-origin");
  res.setHeader("Referrer-Policy", "no-referrer");
  res.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("X-Frame-Options", "DENY");
  const corsOrigin = String(process.env.CORS_ALLOW_ORIGIN || "").trim();
  if (corsOrigin) res.setHeader("Access-Control-Allow-Origin", corsOrigin);
  res.setHeader("Cache-Control", "no-store");
  next();
});

// Reject abusive requests before parsing any body. Expensive endpoints also
// get a smaller budget because they can trigger remote API work.
app.use(rateLimit(requestLimiter, rateLimitMax));
app.use((req, res, next) => {
  // A completed follower archive is a cheap database read, and one hydration
  // legitimately spans several pages. Keep it under the general abuse limit
  // without consuming the smaller remote-work budget used by scan starts.
  const topFollowersArchiveRead = req.method === "GET"
    && /^\/history\/[^/]+\/top-followers\/all\/?$/i.test(req.path);
  // Interaction sync is a bounded local storage exchange, not upstream work;
  // retain the general limiter so a full history can be uploaded in batches.
  const interactionSync = /^\/history\/[^/]+\/interactions\/?$/i.test(req.path);
  if (!topFollowersArchiveRead && !interactionSync && /^\/(admin|analytics|banger|history|official|oauth|onboarding|(?:api\/)?x\/user)(?:\/|$)/i.test(req.path)) {
    return rateLimit(expensiveLimiter, expensiveRateLimitMax)(req, res, next);
  }
  next();
});

// Administrative deletion has a separate credential that must never be
// distributed to app clients. Protect the namespace centrally so future
// operator routes cannot accidentally inherit public bridge access.
app.use("/admin", (req, res, next) => {
  if (!historyAdminToken) {
    res.status(404).json({ error: "not_found" });
    return;
  }
  if (!tokenMatches(requestToken(req), historyAdminToken)) {
    res.setHeader("WWW-Authenticate", "Bearer");
    res.status(401).json({ error: "unauthorized" });
    return;
  }
  next();
});

// Optional protection for self-hosted bridges. Health and OAuth browser
// callbacks remain public; every data endpoint requires the configured token.
app.use((req, res, next) => {
  if (!bridgeApiToken || /^\/health\/?$/i.test(req.path) || (req.path === "/" && !rootUsername(req)) ||
      /^\/(oauth|admin)(?:\/|$)/i.test(req.path)) {
    next();
    return;
  }
  if (tokenMatches(requestToken(req), bridgeApiToken)) {
    next();
    return;
  }
  res.setHeader("WWW-Authenticate", "Bearer");
  res.status(401).json({ error: "unauthorized" });
});

if (process.env.REPORT_PROXY_ENABLED === "true") mountReportProxy(app);

app.get("/admin/top-followers/usage", async (_req, res) => {
  res.json({ ...(await topFollowersBudget.usage()), excludedUsernames: [...topFollowersExcluded].sort() });
});

const historyJsonBody = express.json({ limit: "256kb", strict: true });
const interactionJsonBody = express.json({ limit: "64kb", strict: true });
mountPrimaryProfileRoutes(app, { repository: historyRepository, jsonBody: express.json({ limit: "1kb", strict: true }), onChange: () => topFollowersPriority.invalidate() });

async function trackTopFollowersActivity(req, _res, next) {
  const username = cleanUsername(req.params.username);
  if (username) await recordTopFollowersActivity(username.toLowerCase());
  next();
}

// Both in-memory maps would otherwise grow unbounded on a long-lived public
// instance: expired cache entries are only ever overwritten, and each unique
// client IP leaves a hits bucket behind. Sweep both periodically.
const sweepIntervalMs = Math.max(10_000, Math.min(rateLimitWindowMs, cacheTtlMs));
const sweepTimer = setInterval(() => {
  cache.sweep(2 * cacheTtlMs, "fetchedAt");
  analyticsCache.sweep(2 * analyticsTtlMs, "cachedAt");
  requestLimiter.sweep?.();
  expensiveLimiter.sweep?.();
  cleanupOAuthMaps();
}, sweepIntervalMs);
sweepTimer.unref?.();

let storageHealth = { checkedAt: 0, ok: true };
app.get("/health", async (_req, res) => {
  if (Date.now() - storageHealth.checkedAt >= 5000) {
    try {
      await historyRepository.healthCheck();
      storageHealth = { checkedAt: Date.now(), ok: true };
    } catch (error) {
      console.warn("History readiness check failed:", error?.message || error);
      storageHealth = { checkedAt: Date.now(), ok: false };
    }
  }
  res.status(storageHealth.ok ? 200 : 503).json({
    ok: storageHealth.ok,
    service: "twidget-bridge",
    upstream: "fxtwitter",
    authMode: bridgeApiToken ? "bearer" : "public",
    publicMode: !bridgeApiToken,
    xOAuthConfigured: xOAuthEnabled && Boolean(process.env.X_CLIENT_ID),
    history: {
      enabled: true,
      backend: historyRepository.backendName(),
      maxDays: maxHistoryDays,
      sampleRetentionDays: historySampleRetentionDays || null,
      inactiveAccountDays: historyInactiveAccountDays || null,
      analyticsImport: true,
      archiveBackfill: waybackEnabled,
      topFollowers: {
        serverScans: topFollowersConfigured,
        provider: topFollowersProvider,
        dailyReconciliation: dailyFxReconciliation,
        freshnessHours: topFollowersFreshMs / (60 * 60 * 1000),
        refreshHours: topFollowersRefreshMs / (60 * 60 * 1000),
        trackedRefreshHours: topFollowersTrackedRefreshMs / 3600000,
        trackedFullScanDays: dailyFxReconciliation ? 1 : topFollowersTrackedFullScanMs / 86400000,
        trackedDailyRequestLimit: topFollowersTrackedDailyRequests,
        priority: "reported_primary_active_30d",
        fullScanDays: dailyFxReconciliation ? 1 : topFollowersFullScanDays,
        headCheck: topFollowersHeadCheck,
        headRows: topFollowersHeadRows,
        overlapRows: topFollowersOverlapRows,
        providerOrderingVerified: false,
        activeDays: topFollowersActiveDays,
        retentionDays: topFollowersRetentionDays,
        dailyRequestLimit: topFollowersDailyRequests,
        monthlyRequestLimit: topFollowersMonthlyRequests,
        pageSizeBenchmark: topFollowersBenchmarkResult,
      },
    },
    sharedState: redisClient ? "redis" : "local",
  });
});

app.get("/oauth/x/start", (req, res) => {
  const clientId = process.env.X_CLIENT_ID;
  if (!xOAuthEnabled || !clientId || !process.env.X_CALLBACK_URL) {
    res.status(501).json({ error: "x_oauth_not_configured" });
    return;
  }

  const returnUri = validReturnUri(req.query.return_uri) || process.env.TWIDGET_ANDROID_RETURN_URI || "twidget://oauth/x";
  const redirectUri = xRedirectUri(req);
  const state = base64Url(crypto.randomBytes(24));
  const verifier = base64Url(crypto.randomBytes(32));
  const challenge = base64Url(crypto.createHash("sha256").update(verifier).digest());

  cleanupOAuthMaps();
  if (oauthStates.size >= maxPendingOAuth) {
    res.setHeader("Retry-After", "60");
    res.status(503).json({ error: "oauth_capacity_reached" });
    return;
  }
  oauthStates.set(state, {
    createdAt: Date.now(),
    redirectUri,
    returnUri,
    verifier,
  });

  const url = new URL("https://x.com/i/oauth2/authorize");
  url.searchParams.set("response_type", "code");
  url.searchParams.set("client_id", clientId);
  url.searchParams.set("redirect_uri", redirectUri);
  url.searchParams.set("scope", process.env.X_OAUTH_SCOPES || "users.read tweet.read offline.access");
  url.searchParams.set("state", state);
  url.searchParams.set("code_challenge", challenge);
  url.searchParams.set("code_challenge_method", "S256");
  res.redirect(url.toString());
});

app.get("/oauth/x/callback", async (req, res) => {
  if (!xOAuthEnabled) {
    res.status(404).json({ error: "not_found" });
    return;
  }
  const state = String(req.query.state || "");
  const record = oauthStates.get(state);
  oauthStates.delete(state);

  if (!record) {
    res.redirect(returnUrl(process.env.TWIDGET_ANDROID_RETURN_URI || "twidget://oauth/x", { error: "invalid_state" }));
    return;
  }

  if (req.query.error) {
    res.redirect(returnUrl(record.returnUri, { error: String(req.query.error) }));
    return;
  }

  try {
    const user = await withUpstreamSlot(async () => {
      const token = await exchangeXCode({
        code: String(req.query.code || ""),
        redirectUri: record.redirectUri,
        verifier: record.verifier,
      });
      return fetchXMe(token.access_token);
    });
    cleanupOAuthMaps();
    if (oauthSessions.size >= maxPendingOAuth) {
      res.redirect(returnUrl(record.returnUri, { error: "oauth_capacity_reached" }));
      return;
    }
    const session = base64Url(crypto.randomBytes(24));
    oauthSessions.set(session, {
      createdAt: Date.now(),
      user,
    });
    res.redirect(returnUrl(record.returnUri, {
      session,
      username: user.userName,
      name: user.fullName,
      profile_image: user.profileImage,
    }));
  } catch (error) {
    console.error("X OAuth failed:", error);
    res.redirect(returnUrl(record.returnUri, { error: "oauth_failed" }));
  }
});

app.get("/oauth/x/session/:session", (req, res) => {
  if (!xOAuthEnabled) {
    res.status(404).json({ error: "not_found" });
    return;
  }
  cleanupOAuthMaps();
  const key = String(req.params.session || "");
  const session = oauthSessions.get(key);
  if (!session) {
    res.status(404).json({ error: "session_not_found" });
    return;
  }
  // The deep-link handoff is single-use, limiting exposure if a session URL is
  // copied from browser history or logs.
  oauthSessions.delete(key);
  res.json(session.user);
});

// Keep pre-confirmation handles out of access URLs and the shared history/cache.
app.post("/onboarding/profile", express.json({ limit: "1kb" }), async (req, res) => {
  const username = req.body?.username;
  if (typeof username !== "string" || !/^[A-Za-z0-9_]{1,15}$/.test(username)) {
    return res.status(400).json({ error: "invalid_username" });
  }
  try {
    const suggest = onboardingSuggestions && req.body.suggestions === true;
    const { profile, suggestions } = process.env.TEST_MOCK_UPSTREAM === "1"
      ? { profile: { ...mockProfile(username), profileSource: "mock" } }
      : await withUpstreamSlot(() => lookupOnboardingProfile(username, suggest));
    if (!profile) return res.status(404).json({ error: "profile_not_found", suggestions });
    res.json(profileResponse(profile, { fetchedAt: Date.now(), ttlMs: cacheTtlMs, cacheStatus: "miss" }));
  } catch (error) {
    if (!sendIdentityConflict(res, error)) sendUpstreamFailure(res, "profile_fetch_failed", error);
  }
});

app.get(["/official/user/:username", "/x/user/:username", "/api/x/user/:username"], async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }
  if ((!publicOfficialApi && !bridgeApiToken) || !process.env.X_BEARER_TOKEN) {
    res.status(501).json({ error: "x_api_not_configured" });
    return;
  }

  try {
    const data = await withUpstreamSlot(() => fetchOfficialXProfile(username));
    res.json(data);
  } catch (error) {
    console.error(`Official X API fetch failed for ${username}:`, error);
    sendUpstreamFailure(res, "x_api_fetch_failed", error);
  }
});

// ---- Shared history pool ---------------------------------------------------
// Opt-in clients register the accounts they track and read back the pooled
// per-day history. Ordinary samples remain server-sourced. Explicit X
// Analytics imports submit movements rather than totals and are admitted only
// after reconstruction matches independent live and stored follower anchors.

app.get("/context/follower-events", async (_req, res) => {
  res.setHeader("Cache-Control", "no-store");
  res.json(await followerContext());
});

app.get("/history/:username", async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }
  if (req.query.all !== undefined && !["true", "false", "1", "0"].includes(req.query.all)) {
    return res.status(400).json({ error: "invalid_all_flag" });
  }
  const all = req.query.all === "true" || req.query.all === "1";
  const key = username.toLowerCase();
  const requestedId = req.query.userId;
  if (requestedId !== undefined && (typeof requestedId !== "string" || !/^[0-9]+$/.test(requestedId))) return res.status(400).json({ error: "invalid_user_id" });
  const identity = await historyRepository.getMeta(key);
  if (requestedId && identity.userId && identity.userId !== requestedId) return res.status(409).json({ error: "history_identity_mismatch" });
  if (requestedId && !identity.userId && await historyRepository.hasAccount(key)) {
    try {
      const profile = await withUpstreamSlot(() => fetchFxProfile(username, requestedId));
      if (profile.userId !== requestedId || profile.userName.toLowerCase() !== key) return res.status(409).json({ error: "history_identity_mismatch" });
      if (profile.isPrivate === true) {
        await recordHistorySample(profile);
        return res.status(403).json({ error: "private_account_not_pooled" });
      }
      await recordHistorySample(profile);
    } catch (error) {
      if (!sendIdentityConflict(res, error)) sendUpstreamFailure(res, "history_identity_verification_failed", error);
      return;
    }
  }
  const existing = await historyRepository.getHistory(key, { touch: true });
  if (!existing.length) {
    const accountExists = await historyRepository.hasAccount(key);
    const accountCount = await historyRepository.countAccounts();
    if (!accountExists && accountCount >= maxHistoryAccounts) {
      res.status(503).json({ error: "history_capacity_reached" });
      return;
    }
    if (!accountExists && !(await takeHistoryRegistrationSlot())) {
      res.setHeader("Retry-After", "3600");
      res.status(429).json({ error: "history_registration_limited" });
      return;
    }
    try {
      const profile = await fetchProfileLimited(username, requestedId || "");
      if (profile.isPrivate === true) {
        await recordHistorySample(profile);
        res.status(403).json({ error: "private_account_not_pooled" });
        return;
      }
      const registered = await recordHistorySample(profile, { allowNew: true });
      if (registered === null) {
        res.status(503).json({ error: "history_capacity_reached" });
        return;
      }
      await cache.set(key, { fetchedAt: Date.now(), data: profile }, cacheTtlMs * 2);
      runBackground("Wayback backfill", () => backfillFromWayback(username));
      console.log(`Pool registered ${key}`);
    } catch (error) {
      if (sendIdentityConflict(res, error)) return;
      console.error(`Pool registration failed for ${username}:`, error);
      sendUpstreamFailure(res, "profile_fetch_failed", error);
      return;
    }
  }
  const meta = await historyRepository.getMeta(key);
  res.json({ followerContext: await followerContext(), userName: username, userId: meta.userId || meta.verifiedUserId || "",
    followerChanges: followerChangesFor(meta),
    history: !meta.userId && meta.verifiedUserId ? meta.verifiedHistory || [] : await historyRepository.getHistory(key, { touch: true, all }),
    ...(!meta.userId && meta.verifiedUserId ? { legacyHistory: await historyRepository.getHistory(key, { touch: true, all }), legacyHistoryIdentity: "handle-only" } : {}),
  });
});

app.get("/history/:username/top-followers", trackTopFollowersActivity, async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }
  const key = username.toLowerCase();
  if (!(await historyRepository.hasAccount(key))) {
    res.status(404).json({ error: "top_followers_not_cached" });
    return;
  }
  await historyRepository.getHistory(key, { touch: true });
  const snapshot = await historyRepository.getTopFollowersSnapshot(key, { offset: 0, limit: 5 });
  const meta = await historyRepository.getMeta(key);
  // Send the existing snapshot before doing any scan admission or provider work.
  res.once("finish", () => {
    runBackground(`Top Followers refresh for ${key}`, () => refreshTopFollowersOnReturn(key, username, snapshot, meta, req));
  });
  if (snapshot?.followers?.length) {
    res.json(topFollowersSnapshotResponse(username, snapshot, true));
    return;
  }
  const cached = meta.topFollowers;
  if (!cached || !Array.isArray(cached.top) || !cached.top.length) {
    res.status(404).json({ error: "top_followers_not_cached" });
    return;
  }
  res.json({ userName: username, ...cached });
});

app.get("/history/:username/top-followers/all", trackTopFollowersActivity, async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }
  const offset = queryInteger(req.query.offset, 0, 0, 10_000_000);
  const limit = queryInteger(req.query.limit, 250, 1, 2_000);
  const scanId = req.query.scanId;
  if (offset === null || limit === null ||
      (scanId !== undefined && (typeof scanId !== "string" || !/^[a-zA-Z0-9_-]{1,80}$/.test(scanId)))) {
    res.status(400).json({ error: "invalid_pagination" });
    return;
  }
  const key = username.toLowerCase();
  const snapshot = await historyRepository.getTopFollowersSnapshot(key, { offset, limit, scanId });
  if (!snapshot?.followers?.length && offset === 0) {
    res.status(404).json({ error: "top_followers_not_cached" });
    return;
  }
  if (!snapshot) {
    res.status(404).json({ error: "top_followers_not_cached" });
    return;
  }
  await historyRepository.getHistory(key, { touch: true });
  res.json({
    ...topFollowersSnapshotResponse(username, snapshot, false),
    offset,
    limit,
    nextOffset: snapshot.followers.length && offset + snapshot.followers.length < snapshot.total
      ? offset + snapshot.followers.length
      : null,
  });
});

app.get("/history/:username/top-followers/scan", trackTopFollowersActivity, async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }
  const scan = await historyRepository.getTopFollowersScan(username.toLowerCase());
  if (!scan) {
    res.status(404).json({ error: "top_followers_scan_not_found" });
    return;
  }
  if (scan.status === "running" && !topFollowersJobs.has(username.toLowerCase())) {
    await topFollowersPriority.refresh();
    if ((await topFollowersBudget.status({ primary: topFollowersPriority.isPrimary(username) })).allowed) {
      launchTopFollowersJob(username.toLowerCase(), username, scan);
    }
  }
  res.json(topFollowersScanResponse(username, scan));
});

app.post("/history/:username/top-followers/scan", trackTopFollowersActivity, async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }
  if (topFollowersExcluded.has(username.toLowerCase())) {
    res.status(403).json({ error: "top_followers_account_excluded" });
    return;
  }
  if (!topFollowersConfigured) {
    res.status(503).json({ error: "top_followers_scan_not_configured" });
    return;
  }
  const key = username.toLowerCase();
  if (!(await historyRepository.hasAccount(key))) {
    res.status(409).json({ error: "history_account_not_registered" });
    return;
  }
  const enrollmentMeta = await historyRepository.getMeta(key);
  if (!enrollmentMeta.topFollowersEnrolledAt) {
    await historyRepository.patchMeta(key, { topFollowersEnrolledAt: Date.now() });
  }
  const snapshot = await historyRepository.getTopFollowersSnapshot(key, { offset: 0, limit: 5 });
  if (snapshot && (snapshot.provider || "twitterapis") === topFollowersProvider && Date.now() - snapshot.completedAt < topFollowersFreshMs &&
      !(dailyFxReconciliation && dailyFollowerReconciliationDue(snapshot))) {
    res.json(topFollowersSnapshotResponse(username, snapshot, true));
    return;
  }
  const result = await startClientTopFollowersScan(key, username, req);
  if (result.error) {
    res.setHeader("Retry-After", String(Math.ceil(result.retryMs / 1000)));
    res.status(result.status).json({ error: result.error });
    return;
  }
  if (result.snapshot) {
    res.json(topFollowersSnapshotResponse(username, result.snapshot, true));
    return;
  }
  res.status(202).json(topFollowersScanResponse(username, result.scan));
});

async function refreshTopFollowersOnReturn(key, username, snapshot, meta, req) {
  if (topFollowersExcluded.has(key) || !topFollowersConfigured || (!meta.topFollowersEnrolledAt && !snapshot && !meta.topFollowers)) return;
  if (!(await topFollowersRefreshDecision(key, snapshot || meta.topFollowers))) return;
  await startClientTopFollowersScan(key, username, req);
}

async function topFollowersRefreshDecision(key, snapshot, scan, now = Date.now()) {
  await topFollowersPriority.refresh();
  if ((scan || snapshot) && (scan?.provider || snapshot?.provider || "twitterapis") !== topFollowersProvider) return "full";
  if (dailyFxReconciliation) return dailyFollowerReconciliationDue(snapshot, scan, now) ? "full" : null;
  return topFollowersPriority.refreshKind(key, snapshot, scan, now, topFollowersHeadCheck);
}

// Both explicit starts and returning preview readers share all admission checks.
async function startClientTopFollowersScan(key, username, req) {
  if (topFollowersExcluded.has(key)) return { status: 403, error: "top_followers_account_excluded", retryMs: 0 };
  await topFollowersPriority.refresh();
  const existing = await historyRepository.getTopFollowersScan(key);
  const snapshot = await historyRepository.getTopFollowersSnapshot(key, { offset: 0, limit: 5 });
  const kind = await topFollowersRefreshDecision(key, snapshot, existing);
  // A reusable snapshot does not require paid admission, even if its tier is paused.
  if (existing?.status !== "running" && !kind) return snapshot ? { snapshot } : { scan: existing };
  const budget = await topFollowersBudget.status({ primary: topFollowersPriority.isPrimary(key) });
  if (!budget.allowed) return { status: 429, error: budget.reason, retryMs: Math.max(1000, budget.retryAt - Date.now()) };
  if (existing?.status === "running") {
    if (!topFollowersJobs.has(key)) launchTopFollowersJob(key, username, existing);
    return { scan: existing };
  }
  if (topFollowersActive >= topFollowersMaxConcurrent && !topFollowersPriority.isPrimary(key)) {
    return { status: 503, error: "top_followers_scan_capacity_reached", retryMs: 15_000 };
  }
  const clientDaily = await topFollowersPerIpDailyLimiter.take(req.ip || req.socket?.remoteAddress || "unknown");
  if (clientDaily.capacityReached || clientDaily.count > topFollowersDailyStartsPerIp) {
    return { status: 429, error: "top_followers_client_daily_limit_reached", retryMs: clientDaily.retryMs };
  }
  const daily = await topFollowersDailyLimiter.take("all");
  if (daily.capacityReached || daily.count > topFollowersDailyStarts) {
    return { status: 429, error: "top_followers_daily_limit_reached", retryMs: daily.retryMs };
  }
  const scan = await prepareTopFollowersScan(key, kind, snapshot);
  launchTopFollowersJob(key, username, scan);
  return { scan };
}

app.post("/history/:username/top-followers", requireTopFollowersPublisher, historyJsonBody, async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }
  const key = username.toLowerCase();
  if (!(await historyRepository.hasAccount(key))) {
    res.status(409).json({ error: "history_account_not_registered" });
    return;
  }
  const cached = prepareTopFollowersCache(req.body);
  if (!cached) {
    res.status(400).json({ error: "invalid_top_followers" });
    return;
  }
  const meta = await historyRepository.getMeta(key);
  await historyRepository.patchMeta(key, {
    topFollowers: cached,
    topFollowersEnrolledAt: meta.topFollowersEnrolledAt || Date.now(),
  });
  await historyRepository.getHistory(key, { touch: true });
  res.status(201).json({ userName: username, ...cached });
});

app.get("/history/:username/interactions", async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) return res.status(400).json({ error: "invalid_username" });
  const key = username.toLowerCase();
  if (!(await historyRepository.hasAccount(key))) return res.status(404).json({ error: "history_account_not_registered" });
  const meta = await historyRepository.getMeta(key);
  res.json({ userName: username, userId: meta.userId || meta.verifiedUserId || "", ...(await historyRepository.getInteractions(key)) });
});

app.post("/history/:username/interactions", interactionJsonBody, async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) return res.status(400).json({ error: "invalid_username" });
  const key = username.toLowerCase();
  if (!(await historyRepository.hasAccount(key))) return res.status(404).json({ error: "history_account_not_registered" });
  const meta = await historyRepository.getMeta(key);
  const userId = meta.userId || meta.verifiedUserId;
  if (!/^[0-9]+$/.test(userId || "") || req.body?.userId !== userId) return res.status(409).json({ error: "history_identity_mismatch" });
  let data;
  try { data = normalizeInteractionData(req.body); }
  catch { return res.status(400).json({ error: "invalid_interactions" }); }
  if (!(await historyRepository.storeInteractions(key, data, { expectedUserId: userId, fillOnly: !bridgeApiToken }))) return res.status(409).json({ error: "history_account_not_registered" });
  res.json({ userId, ...(await historyRepository.getInteractions(key)) });
});

app.post("/history/:username/analytics-import", historyJsonBody, async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }
  const key = username.toLowerCase();
  const existing = await historyRepository.getHistory(key, { touch: true, all: true });
  if (!existing.length) {
    res.status(409).json({ error: "insufficient_trusted_history" });
    return;
  }
  try {
    // Imports need a fresh count for this exact account. FxTwitter's handle
    // lookup can fail while its numeric-ID route still works.
    const meta = await historyRepository.getMeta(key);
    const userId = meta.userId || meta.verifiedUserId || "";
    const profile = userId
      ? await withUpstreamSlot(() => fetchFxProfile(username, userId))
      : await fetchProfileLimited(username);
    if (!/^[0-9]+$/.test(profile.userId || "") || profile.userName.toLowerCase() !== key || (userId && profile.userId !== userId)) {
      return res.status(409).json({ error: "history_identity_mismatch" });
    }
    if (profile.isPrivate === true) {
      await recordHistorySample(profile);
      res.status(403).json({ error: "private_account_not_pooled" });
      return;
    }
    if (!profileMetricKnown(profile, "followersCount")) {
      res.status(503).json({ error: "current_followers_unavailable" });
      return;
    }
    const validation = prepareAnalyticsImport({
      movements: req.body?.movements,
      currentFollowers: numberValue(profile.followersCount),
      existing: meta.userId || !meta.verifiedHistory?.length
        ? existing
        : mergeSamples(existing, meta.verifiedHistory, { maxHistoryDays: Number.MAX_SAFE_INTEGER, now: Date.now() }),
    });
    if (!validation.ok) {
      const status = validation.error === "insufficient_trusted_history" ? 409 :
        validation.error === "analytics_trend_mismatch" ? 422 : 400;
      res.status(status).json({ error: validation.error, ...(validation.detail ? { detail: validation.detail } : {}) });
      return;
    }
    let interactionRows;
    try {
      interactionRows = normalizeInteractionData({ daily: req.body.movements.map(row => ({
        date: row.date, likes: row.likes, reposts: row.reposts, replies: row.replies,
        shares: row.shares, quotes: row.quotes, bookmarks: row.bookmarks, views: row.impressions,
      })), posts: [] });
    } catch { return res.status(400).json({ error: "invalid_interactions" }); }
    await recordHistorySample(profile);
    if (!(await historyRepository.storeInteractions(key, interactionRows, {
      expectedUserId: profile.userId, fillOnly: !bridgeApiToken,
    }))) return res.status(409).json({ error: "history_identity_mismatch" });
    const history = meta.userId
      ? await historyRepository.storeSamples(key, validation.samples, {
        preferExisting: true, requireExisting: true, expectedUserId: profile.userId,
      })
      : await historyRepository.storeVerifiedHistory(key, profile.userId, validation.samples, { preferExisting: true });
    if (!history?.length) return res.status(409).json({ error: "history_identity_mismatch" });
    await cache.set(key, { fetchedAt: Date.now(), data: profile }, cacheTtlMs * 2);
    console.log(`X Analytics import for ${key}: accepted ${validation.samples.length}, checked ${validation.checkedAnchors} anchors`);
    res.json({
      accepted: validation.samples.length,
      checkedAnchors: validation.checkedAnchors,
      history,
    });
  } catch (error) {
    if (sendIdentityConflict(res, error)) return;
    console.error(`X Analytics import failed for ${username}:`, error);
    sendUpstreamFailure(res, "profile_fetch_failed", error);
  }
});

// Public callers can move only ID-bound records. Legacy attestation stays behind admin auth.
async function handleAccountRename(req, res, allowLegacy) {
  const old = cleanUsername(req.params.username).toLowerCase();
  const next = cleanUsername(req.body?.username).toLowerCase();
  const userId = stringValue(req.body?.userId);
  if (!old || !next || old === next || !/^[0-9]+$/.test(userId)) return res.status(400).json({ error: "invalid_handle_change" });
  try {
    const profile = await fetchProfileLimited(next, userId);
    if (profile.isPrivate === true) await recordHistorySample(profile);
    if (profile.userId !== userId || profile.userName.toLowerCase() !== next || profile.isPrivate === true) {
      return res.status(409).json({ error: "destination_identity_conflict" });
    }
    const result = await historyRepository.renameAccount(old, next, userId, { allowLegacy });
    invalidateAnalytics(old);
    invalidateAnalytics(next);
    await analyticsArchive.renameAccount(old, next, userId);
    await Promise.all([clearAccountCaches(old), clearAccountCaches(next)]);
    res.json({ ...result, userName: next, userId });
  } catch (error) {
    if (sendIdentityConflict(res, error)) return;
    if (["source_identity_unverified", "destination_identity_conflict"].includes(error?.message)) return res.status(409).json({ error: error.message });
    console.error("Account handle migration failed:", error.message);
    res.status(503).json({ error: "handle_migration_failed" });
  }
}
app.post("/history/:username/handle", historyJsonBody, (req, res) => handleAccountRename(req, res, false));
app.post("/admin/history/:username/handle", historyJsonBody, (req, res) => handleAccountRename(req, res, req.body?.attestLegacyIdentity === true));

app.delete("/admin/history/:username", async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }
  await deleteAccountData(username.toLowerCase());
  res.status(204).end();
});

// ---- Post analytics --------------------------------------------------------
// Reach + engagement over the recent timeline, plus the 7-day best/worst posts.
// Timeline fetches are heavier than a profile lookup, so results are cached.

app.get("/banger/:username", async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) return res.status(400).json({ error: "invalid_username" });
  const key = username.toLowerCase();
  try {
    let pending = bangerInFlight.get(key);
    if (!pending) {
      pending = withUpstreamSlot(() => refreshBanger(username))
        .finally(() => bangerInFlight.delete(key));
      bangerInFlight.set(key, pending);
    }
    const state = await pending;
    res.json(publicBangerState(state));
  } catch (error) {
    console.error(`Banger scan failed for ${username}:`, error?.message ?? error);
    if (sendHistoryPolicyFailure(res, error)) return;
    try {
      const stale = normalizeBangerState((await historyRepository.getMeta(key)).banger);
      if (stale.post) {
        res.setHeader("Warning", '110 - "Response is stale"');
        res.json(publicBangerState(stale));
        return;
      }
    } catch (storageError) {
      console.warn(`Unable to read stale banger for ${username}:`, storageError?.message ?? storageError);
    }
    sendUpstreamFailure(res, "banger_failed", error);
  }
});

const analyticsTtlMs = envInteger("ANALYTICS_TTL_SECONDS", 2700, 60, 86400) * 1000; // 45 min
const analyticsPostCount = envInteger("ANALYTICS_POST_COUNT", 100, 1, 200);
const analyticsInFlight = new Map();

// Explicit bounded requests; each successful page checkpoints durable progress.
app.post("/analytics/:username/backfill", async (req, res) => {
  const username = cleanUsername(req.params.username)?.toLowerCase();
  if (!username) return res.status(400).json({ error: "invalid_username" });
  if (req.query.restart !== undefined && !["true", "false", "1", "0"].includes(req.query.restart)) return res.status(400).json({ error: "invalid_restart_flag" });
  try {
    const result = await withAnalyticsObservation(username, async signal => {
      const stored = await analyticsArchive.get(username);
      const profile = stored.userId ? await withUpstreamSlot(() => fetchFxProfile(username, stored.userId)) : await fetchProfileLimited(username);
      if (profile.userName.toLowerCase() !== username) throw new Error("profile_identity_mismatch");
      if (profile.isPrivate === true) await recordHistorySample(profile);
      if (!profile.userId || profile.isPrivate !== false) throw new Error("public_profile_required");
      signal.throwIfAborted();
      const archived = await withUpstreamSlot(() => backfillAnalytics({ username, profile, archive: analyticsArchive,
        normalize: normalizeFxStatus, baseUrl: fxApiBaseUrl, maxPages: envInteger("ANALYTICS_BACKFILL_PAGES", 2, 1, 5),
        restart: req.query.restart === "true" || req.query.restart === "1", signal }));
      signal.throwIfAborted();
      return archived;
    });
    res.setHeader("Cache-Control", "no-store");
    if (!result) return res.status(409).json({ error: "backfill_in_progress" });
    return res.json(result);
  } catch (error) {
    if (error?.message === "public_profile_required") return res.status(403).json({ error: error.message });
    if (sendIdentityConflict(res, error)) return;
    console.error("Analytics backfill failed:", error);
    sendUpstreamFailure(res, "analytics_backfill_failed", error);
  }
});

app.get("/analytics/:username", async (req, res) => {
  const username = cleanUsername(req.params.username);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }
  if (req.query.all !== undefined && !["true", "false", "1", "0"].includes(req.query.all)) return res.status(400).json({ error: "invalid_all_flag" });
  const key = username.toLowerCase();
  if (req.query.all === "true" || req.query.all === "1") {
    res.setHeader("Cache-Control", "no-store");
    const cachedProfile = (await cache.get(key))?.data;
    if (cachedProfile?.isPrivate === true) return res.status(403).json({ error: "private_account_not_pooled" });
    const archive = await analyticsArchive.get(key);
    const meta = await historyRepository.getMeta(key);
    const ownerId = cachedProfile?.userId || meta.userId || meta.verifiedUserId;
    if (archive.userId && ownerId && archive.userId !== ownerId) {
      return res.status(409).json({ error: "profile_identity_mismatch" });
    }
    return res.json(archive);
  }
  if ((await cache.get(key))?.data?.isPrivate === true) {
    return res.status(403).json({ error: "private_account_not_pooled" });
  }
  const cached = await analyticsCache.get(key);
  if (cached && Date.now() - cached.cachedAt < (cached.data.statusesInspected > 0 ? analyticsTtlMs : Math.min(analyticsTtlMs, 60_000))) {
    res.setHeader("X-Twidget-Cache", "hit");
    setPublicCache(res, 900);
    res.json(analyticsResponse(cached.data, { fetchedAt: cached.cachedAt, ttlMs: analyticsTtlMs, cacheStatus: "hit" }));
    return;
  }
  try {
    // Collapse concurrent requests for the same account onto one fetch.
    let pending = analyticsInFlight.get(key);
    if (!pending) {
      pending = withUpstreamSlot(() => computeAnalytics(username))
        .finally(() => analyticsInFlight.delete(key));
      analyticsInFlight.set(key, pending);
    }
    const data = await pending;
    const fetchedAt = data.cachedAt;
    await analyticsCache.set(key, { cachedAt: fetchedAt, data }, analyticsTtlMs * 2);
    res.setHeader("X-Twidget-Cache", "miss");
    setPublicCache(res, 900);
    res.json(analyticsResponse(data, { fetchedAt, ttlMs: analyticsTtlMs, cacheStatus: "miss" }));
  } catch (error) {
    console.error(`Analytics failed for ${username}:`, error?.message ?? error);
    if (sendHistoryPolicyFailure(res, error)) return;
    if (cached) {
      res.setHeader("X-Twidget-Cache", "stale");
      res.setHeader("Warning", '110 - "Response is stale"');
      setPublicCache(res, 60);
      return res.json(analyticsResponse(cached.data, { fetchedAt: cached.cachedAt, ttlMs: analyticsTtlMs, cacheStatus: "stale" }));
    }
    sendUpstreamFailure(res, "analytics_failed", error);
  }
});

function computeAnalytics(username) {
  return withAnalyticsObservation(username.toLowerCase(), signal => computeWeeklyAnalytics(username, signal));
}

async function computeWeeklyAnalytics(username, signal) {
  const profile = await fetchFxProfile(username);
  if (profile.isPrivate === true) {
    await recordHistorySample(profile);
    throw new Error("private_account_not_pooled");
  }
  const weekAgo = Date.now() - 7 * 24 * 60 * 60 * 1000;
  const activity = await fetchFxWeeklyPosts(username, weekAgo, profile.userId, signal);
  signal.throwIfAborted();
  const posts = activity.posts;
  await analyticsArchive.record(username.toLowerCase(), profile.userId,
    activity.archiveCandidates || activity.bestCandidates || posts, null, null, signal);
  signal.throwIfAborted();
  const postCount = posts.length;
  const dashboard = dashboardStats(posts, activity.bestCandidates || posts, activity.complete);
  const views = posts.filter(post => post.viewsKnown).map(post => post.views);
  const engaged = posts.filter(post => post.likesKnown && post.repliesKnown && post.repostsKnown && post.quotesKnown);
  const engagements = engaged.map(post => post.engagements);
  const likes = posts.filter(post => post.likesKnown).map(post => post.likes);
  const replies = posts.filter(post => post.repliesKnown).map(post => post.replies);
  const totalViews = dashboard.totals.views;
  const totalEngagements = engaged.length && engaged.length === posts.length ? sum(engagements) : null;
  const paired = engaged.filter(post => post.viewsKnown && post.views > 0);
  const rateViews = sum(paired.map(post => post.views));
  const { best, worst } = weeklyWinners(posts, activity.bestCandidates || posts);

  return {
    userName: username,
    followers: profile.followersCount,
    postCount,
    replyCount: (activity.bestCandidates || posts).filter(post => post.isReply).length,
    postsAnalyzed: postCount,
    statusesInspected: activity.statusesInspected ?? postCount,
    isSampled: !activity.complete,
    dashboardStats: dashboard,
    windowDays: 7,
    reach: {
      totalViews,
      avgViews: views.length ? mean(views) : null,
      medianViews: views.length ? median(views) : null,
      avgViewsPerFollower: profile.followersCount > 0 && views.length ? mean(views) / profile.followersCount : null,
    },
    engagement: {
      totalEngagements,
      avgEngagements: engagements.length ? mean(engagements) : null,
      medianEngagements: engagements.length ? median(engagements) : null,
      avgEngagementsPerFollower: profile.followersCount > 0 && engagements.length ? mean(engagements) / profile.followersCount : null,
      engagementRate: rateViews > 0 ? sum(paired.map(post => post.engagements)) / rateViews : null,
    },
    benchmarks: {
      medianLikes: likes.length ? median(likes) : null,
      medianReplies: replies.length ? median(replies) : null,
    },
    // Require two posts with a full day of exposure before naming a quietest one.
    best,
    worst,
    // Original-post guidance stays separate from reply comparisons below.
    recentPosts: posts.slice(0, 50).map((post) => ({
      ...post,
      text: post.text.slice(0, 180),
    })),
    // Replies remain separate from all original-post aggregates and streaks.
    recentReplies: coachingReplies(activity.bestCandidates || []),
    // Original-post timestamps let clients build streaks without counting replies.
    activityTimestamps: posts.map((post) => post.ts),
    activityComplete: activity.complete,
    cachedAt: Date.now(),
  };
}

async function refreshBanger(username) {
  const key = username.toLowerCase();
  const profile = await fetchFxProfile(username);
  if (profile.isPrivate === true) {
    await recordHistorySample(profile);
    throw new Error("private_account_not_pooled");
  }
  if (!(await historyRepository.hasAccount(key))) {
    if (await historyRepository.countAccounts() >= maxHistoryAccounts) throw new Error("history_capacity_reached");
    if (!(await takeHistoryRegistrationSlot())) throw new Error("history_registration_limited");
    const registered = await recordHistorySample(profile, { allowNew: true });
    if (registered === null) throw new Error("history_capacity_reached");
  }
  const meta = await historyRepository.getMeta(key);
  let state = normalizeBangerState(meta.banger);
  if (state.version !== bangerScoringVersion) {
    // Rescan under the likes-led ranking, including posts without views.
    state = { ...normalizeBangerState(null), post: state.post, score: state.post ? bangerScore(state.post) : 0 };
  }
  // A raised BANGER_MAX_POSTS lets a previously capped scan resume from its cursor.
  if (state.capped && state.postsScanned < bangerMaxPosts) state.capped = false;
  let cursor = state.complete || state.capped ? "" : state.cursor;
  const pages = state.complete || state.capped ? 1 : bangerPagesPerRequest;
  const seenCursors = new Set(state.recentCursors);
  const cursorHash = value => crypto.createHash("sha256").update(value).digest("hex");
  if (cursor) seenCursors.add(cursorHash(cursor));
  for (let pageIndex = 0; pageIndex < pages; pageIndex += 1) {
    let page;
    try {
      page = await fetchFxStatusPage(username, cursor, profile.userId);
    } catch (error) {
      if (!state.post) throw error;
      break;
    }
    for (const status of page.results) {
      if (!ownFxPostEligible(status, key, { includeReplies: true })) continue;
      const post = normalizeFxStatus(status);
      if (!state.complete && !state.capped) state.postsScanned += 1;
      const score = bangerScore(post);
      if (!state.post || compareBangers(post, state.post) > 0 || post.url === state.post.url) {
        state.post = post;
        state.score = score;
      }
      if (state.postsScanned >= bangerMaxPosts) break;
    }
    if (state.postsScanned >= bangerMaxPosts) state.capped = true;
    if (state.complete || state.capped) break;
    if (!page.results.length) {
      state.complete = true;
      state.cursor = "";
      break;
    }
    if (!page.cursor || seenCursors.has(cursorHash(page.cursor))) {
      state.complete = true;
      state.cursor = "";
      break;
    }
    seenCursors.add(cursorHash(page.cursor));
    state.cursor = page.cursor;
    cursor = page.cursor;
  }
  state.recentCursors = state.complete ? [] : [...seenCursors].slice(-32);
  state.version = bangerScoringVersion;
  state.updatedAt = Date.now();
  await historyRepository.patchMeta(key, { banger: state });
  return state;
}

async function fetchFxStatusPage(username, cursor = "", userId = "") {
  const id = await resolveFxUserId(username, userId);
  const url = new URL(`${fxProfileUrl(username, id, fxApiBaseUrl)}/statuses`);
  url.searchParams.set("count", "100");
  if (cursor) url.searchParams.set("cursor", cursor);
  const response = await fetch(url, {
    headers: { Accept: "application/json", "User-Agent": "TwidgetBridge/0.1" },
    signal: AbortSignal.timeout(15000),
  });
  if (response.status === 204) return { results: [], cursor: "" };
  const json = await response.json().catch(() => ({}));
  if (!response.ok || numberValue(json.code) >= 400) {
    throw new Error(`FxTwitter statuses ${response.status}: ${stringValue(json.message) || "request failed"}`);
  }
  return {
    results: Array.isArray(json.results) ? json.results : [],
    cursor: stringValue(json.cursor?.bottom),
  };
}

function normalizeBangerState(value) {
  const state = value && typeof value === "object" ? value : {};
  return {
    version: numberValue(state.version),
    post: state.post && typeof state.post === "object" ? state.post : null,
    score: Number.isFinite(Number(state.score)) ? Number(state.score) : 0,
    complete: Boolean(state.complete),
    capped: Boolean(state.capped),
    postsScanned: numberValue(state.postsScanned),
    cursor: stringValue(state.cursor),
    recentCursors: Array.isArray(state.recentCursors) ? state.recentCursors.slice(-32) : [],
    updatedAt: numberValue(state.updatedAt),
  };
}

function publicBangerState(state) {
  return {
    post: state.post,
    score: state.score,
    complete: state.complete,
    capped: state.capped,
    postsScanned: state.postsScanned,
    updatedAt: state.updatedAt,
  };
}

async function fetchFxWeeklyPosts(username, weekAgo, userId = "", signal) {
  if (process.env.TEST_MOCK_UPSTREAM === "1") return { posts: [], complete: true };
  const key = username.toLowerCase();
  const identityMeta = await historyRepository.getMeta(key);
  const ownerId = fxUserId(userId, identityMeta.userId, identityMeta.verifiedUserId, (await cache.get(key))?.data?.userId);
  const page = await fetchTimelinePage(ownerId ? `id:${ownerId}` : username, null, fetch, 'auto', analyticsPostCount, fxApiBaseUrl);
  const requested = username.toLowerCase();
  const results = page.results;
  const posts = results
    .filter((status) => isWeeklyOwnPost(status, requested, weekAgo))
    .map(normalizeFxStatus)
    .sort((a, b) => b.ts - a.ts);
  const eligible = results.filter(status => ownFxPostEligible(status, requested, { windowStart: weekAgo, includeReplies: true }));
  const bestCandidates = eligible.map(normalizeFxStatus);
  if (ownerId) {
    const capturedAt = Date.now();
    const snapshots = eligible.map(status => fxInteractionSnapshot(status, capturedAt)).filter(Boolean);
    signal?.throwIfAborted();
    if (snapshots.length) await historyRepository.storeInteractions(key, { daily: [], posts: snapshots },
      { expectedUserId: ownerId, provider: true });
  }
  const archiveCandidates = results.filter(status => ownFxPostEligible(status, requested, { windowStart: 1, includeReplies: true })).map(normalizeFxStatus);
  // The final dated row is the boundary because an older pinned post can be first.
  const pageBoundary = results.findLast(status => status && timestampForStatus(status) > 0);
  return { posts, bestCandidates, archiveCandidates, statusesInspected: results.length,
    complete: !page.cursor || !results.length || Boolean(pageBoundary && timestampForStatus(pageBoundary) <= weekAgo) };
}

function normalizeFxStatus(status) {
  const likes = numberValue(status.likes);
  const reposts = numberValue(status.reposts);
  const replies = numberValue(status.replies);
  const quotes = numberValue(status.quotes);
  const textParts = displayTextAndLinks(status);
  return {
    id: stringValue(status.id),
    url: stringValue(status.url),
    text: textParts.text,
    ...coachingFields(status),
    links: textParts.links,
    views: numberValue(status.views),
    likesKnown: status.likes != null,
    repostsKnown: status.reposts != null,
    repliesKnown: status.replies != null,
    quotesKnown: status.quotes != null,
    likes,
    replies,
    reposts,
    quotes,
    ...postCounters(status),
    engagements: likes + reposts + replies + quotes,
    ts: timestampForStatus(status),
    createdAt: stringValue(status.created_at),
    authorName: stringValue(status.author?.name),
    authorUserName: stringValue(status.author?.screen_name),
    authorAvatar: highResolutionProfileImageUrl(status.author?.avatar_url),
    media: mediaForStatus(status),
  };
}

function isWeeklyOwnPost(status, requestedUsername, weekAgo) {
  return ownFxPostEligible(status, requestedUsername, { windowStart: weekAgo });
}

function timestampForStatus(status) {
  return numberValue(status.created_timestamp) * 1000 || new Date(status.created_at || 0).getTime() || 0;
}

function displayTextAndLinks(status) {
  const raw = status.raw_text && typeof status.raw_text === "object" ? status.raw_text : null;
  let text = stringValue(status.text).trim() || stringValue(raw?.text).trim();
  const facets = Array.isArray(raw?.facets) ? raw.facets : [];
  const links = facets
    .map((facet) => ({
      type: stringValue(facet.type),
      original: stringValue(facet.original),
      display: stringValue(facet.display),
      replacement: stringValue(facet.replacement),
    }))
    .filter((facet) => facet.type === "url" && facet.display && (facet.replacement || facet.original))
    .map((facet) => ({ display: facet.display, url: facet.replacement || facet.original }));

  for (const link of links) {
    if (!text.includes(link.display)) {
      text = `${text} ${link.display}`.trim();
    }
  }
  return { text: collapseText(text), links };
}

function mediaForStatus(status) {
  const all = Array.isArray(status.media?.all) ? status.media.all : [];
  return all
    .map((item) => ({
      type: stringValue(item.type),
      url: stringValue(item.thumbnail_url) || stringValue(item.url),
      alt: stringValue(item.altText),
      width: numberValue(item.width),
      height: numberValue(item.height),
    }))
    .filter((item) => item.url)
    .slice(0, 4);
}

function collapseText(value) {
  return Array.from(stringValue(value).replace(/\s+/g, " ").trim()).slice(0, 180).join("");
}

function sum(values) {
  return values.reduce((total, value) => total + value, 0);
}

function mean(values) {
  return values.length ? sum(values) / values.length : 0;
}

function median(values) {
  if (!values.length) return 0;
  const sorted = [...values].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  return sorted.length % 2 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2;
}

function maxBy(items, selector) {
  return items.reduce((best, item) => (best === null || selector(item) > selector(best) ? item : best), null);
}

function minBy(items, selector) {
  return items.reduce((worst, item) => (worst === null || selector(item) < selector(worst) ? item : worst), null);
}

app.get(["/user/:username", "/users/:username", "/details/:username"], async (req, res) => {
  await handleUser(req.params.username, res, req.query.userId);
});

function rootUsername(req) {
  return String(req.query.username ?? "").trim();
}

app.get("/", async (req, res) => {
  const username = rootUsername(req);
  if (!username) {
    res.json({
      ok: true,
      service: "twidget-bridge",
      routes: ["/health", "/user/:username", "/?username=:username"],
    });
    return;
  }

  await handleUser(username, res, req.query.userId);
});

app.use((_req, res) => {
  res.status(404).json({ error: "not_found" });
});

app.use((error, _req, res, _next) => {
  console.error(error);
  // Body-parser rejections (bad JSON, oversize payload) carry their own status.
  const status = Number(error?.status || error?.statusCode);
  res.status(status >= 400 && status < 600 ? status : 500).json({ error: "internal_error" });
});

const server = app.listen(port, "0.0.0.0", () => {
  console.log(`Twidget bridge listening on ${port}`);
  if (!bridgeApiToken && (process.env.NODE_ENV === "production" || process.env.RAILWAY_ENVIRONMENT)) {
    console.warn("BRIDGE_API_TOKEN is not set; data routes are public and rate-limited only.");
  }
  if (!topFollowersPublishToken && (process.env.NODE_ENV === "production" || process.env.RAILWAY_ENVIRONMENT)) {
    console.warn("TOP_FOLLOWERS_PUBLISH_TOKEN is not set; shared ranking writes are disabled.");
  }
});
server.requestTimeout = envInteger("REQUEST_TIMEOUT_MS", 30_000, 1_000, 300_000);
server.headersTimeout = envInteger("HEADERS_TIMEOUT_MS", 15_000, 1_000, server.requestTimeout);
server.keepAliveTimeout = envInteger("KEEP_ALIVE_TIMEOUT_MS", 5_000, 1_000, 60_000);
server.maxHeadersCount = envInteger("MAX_HEADERS_COUNT", 100, 20, 1000);
server.maxRequestsPerSocket = envInteger("MAX_REQUESTS_PER_SOCKET", 100, 1, 10000);

// Drain requests and checkpointing jobs before closing their shared clients.
for (const signal of ["SIGTERM", "SIGINT"]) {
  process.on(signal, () => {
    if (shuttingDown) return;
    console.log(`${signal} received, shutting down`);
    shuttingDown = true;
    shutdownSignal.abort();
    clearInterval(refreshTimer);
    clearTimeout(bootRefreshTimer);
    clearInterval(pruneTimer);
    clearInterval(sweepTimer);
    topFollowersQueue.clear();
    void shutdown().catch(error => {
      console.error("Bridge shutdown failed:", error);
      process.exitCode = 1;
    });
  });
}

async function shutdown() {
  const requestsDrained = new Promise(resolve => server.close(resolve));
  await Promise.allSettled([requestsDrained, ...backgroundJobs, ...topFollowersJobs.values()]);
  const results = await Promise.allSettled([
    analyticsArchive.close(),
    topFollowersBudget.close(),
    historyRepository.close(),
    ...[...activeJobLocks].map(release => release()),
  ]);
  for (const result of results) {
    if (result.status === "rejected") console.error("Shutdown checkpoint failed:", result.reason);
  }
  await redisClient?.quit();
  process.exit(results.some(result => result.status === "rejected") ? 1 : 0);
}

function runBackground(name, run) {
  if (shuttingDown) return;
  const job = Promise.resolve().then(run)
    .catch(error => console.warn(`${name} failed:`, error?.message || error))
    .finally(() => backgroundJobs.delete(job));
  backgroundJobs.add(job);
}

async function waitDuringJob(ms) {
  try { await delay(ms, undefined, { signal: shutdownSignal.signal }); }
  catch (error) { if (error?.name !== "AbortError") throw error; }
}

// Record a daily sample for every account the store has ever seen, whether or
// not any client asks for it today — history accumulates while phones are off.
const triggerRefresh = () => runBackground("History refresh", refreshKnownAccounts);
const refreshTimer = setInterval(triggerRefresh, historyRefreshMs);
refreshTimer.unref?.();
const bootRefreshTimer = setTimeout(triggerRefresh, 15_000);
bootRefreshTimer.unref?.();
if (topFollowersBenchmarkUsername) {
  const benchmarkBoot = setTimeout(() => runBackground("Top Followers benchmark", runTopFollowersBenchmark), 5_000);
  benchmarkBoot.unref?.();
}
const pruneTimer = setInterval(() => runBackground("History retention", pruneHistory), historyPruneMs);
pruneTimer.unref?.();

let refreshing = false;
async function refreshKnownAccounts() {
  if (refreshing || shuttingDown) return;
  refreshing = true;
  let releaseLock;
  try {
    releaseLock = await acquireJobLock("history-refresh", Math.max(historyRefreshMs, 10 * 60 * 1000));
    if (!releaseLock || shuttingDown) return;
    const today = startOfDay(Date.now());
    const accounts = await historyRepository.listAccounts();
    try { await scheduleTopFollowersRefreshes(accounts); }
    catch (error) { console.warn("Unable to schedule Top Followers refreshes:", error?.message || error); }
    for (const key of accounts) {
      if (shuttingDown) return;
      try {
        const latest = (await historyRepository.getHistory(key)).at(-1);
        if (latest && latest.ts >= today) continue;
        const profile = await fetchProfileLimited(key);
        await recordHistorySample(profile);
        await cache.set(key, { fetchedAt: Date.now(), data: profile }, cacheTtlMs * 2);
        console.log(`Daily refresh recorded ${key}`);
        if (!shuttingDown && profile.isPrivate !== true) {
          // Keep public post snapshots fresh on the same bounded daily schedule.
          try { await withUpstreamSlot(() => computeAnalytics(key)); }
          catch (error) { console.warn(`Interaction refresh failed for ${key}:`, error?.message ?? error); }
        }
      } catch (error) {
        console.warn(`Daily refresh failed for ${key}:`, error);
      }
      await waitDuringJob(3000);
    }
    if (waybackEnabled) {
      for (const key of accounts) {
        if (shuttingDown) return;
        await backfillFromWayback(key);
      }
    }
  } finally {
    await releaseLock?.();
    refreshing = false;
  }
}

async function prepareTopFollowersScan(key, kind, snapshot) {
  // Daily profile/history samples use the free profile source. No paid lookup
  // is needed for the growth delta. Unknown/stale samples use overlap alone.
  const latest = (await historyRepository.getHistory(key)).at(-1);
  const followersCount = latest?.followersKnown !== false && latest?.ts >= Date.now() - 26 * 60 * 60 * 1000
    ? latest.followers : null;
  const plan = topFollowersScanPlan({ kind, snapshot, followersCount, buffer: topFollowersHeadRows, overlap: topFollowersOverlapRows });
  return historyRepository.startTopFollowersScan(key, crypto.randomUUID(), Date.now(), {
    kind, plan: { ...plan, provider: topFollowersProvider }, refreshMs: kind === "head" ? topFollowersPriority.cadence(key).refreshMs : 0,
  });
}

async function scheduleTopFollowersRefreshes(accounts) {
  if (!topFollowersConfigured) return;
  if (!(await topFollowersBudget.status()).allowed) return;
  await topFollowersPriority.refresh();
  const now = Date.now();
  let dormant = 0;
  const ordered = [...accounts].sort((a, b) => Number(topFollowersPriority.isPrimary(b)) - Number(topFollowersPriority.isPrimary(a)));
  for (const key of ordered) {
    if (shuttingDown) return;
    if (topFollowersExcluded.has(key)) continue;
    if (!(await topFollowersBudget.status({ primary: topFollowersPriority.isPrimary(key) })).allowed) continue;
    try {
      const [snapshot, scan, meta] = await Promise.all([
        historyRepository.getTopFollowersSnapshot(key, { offset: 0, limit: 1 }),
        historyRepository.getTopFollowersScan(key),
        historyRepository.getMeta(key),
      ]);
      if (!meta.topFollowersEnrolledAt && !snapshot && !scan && !meta.topFollowers) continue;
      if (scan?.status === "running") {
        launchTopFollowersJob(key, key, scan);
        continue;
      }
      if (!meta.topFollowersLastSeenAt) {
        meta.topFollowersLastSeenAt = meta.topFollowersEnrolledAt || now;
        await historyRepository.recordTopFollowersActivity(key, meta.topFollowersLastSeenAt);
      }
      if (!topFollowersPriority.isPrimary(key) && now - meta.topFollowersLastSeenAt > topFollowersActiveDays * 24 * 60 * 60 * 1000) {
        dormant += 1;
        continue;
      }
      const kind = await topFollowersRefreshDecision(key, snapshot || meta.topFollowers, scan, now);
      if (!kind) continue;
      const started = await prepareTopFollowersScan(key, kind, snapshot);
      launchTopFollowersJob(key, key, started);
      console.log(`Top Followers ${kind} refresh queued for ${key}`);
    } catch (error) {
      console.warn(`Unable to queue daily Top Followers refresh for ${key}:`, error?.message || error);
    }
  }
  console.log(`Top Followers refresh skipped ${dormant} dormant accounts`);
}

async function pruneHistory() {
  const releaseLock = await acquireJobLock("history-prune", historyPruneMs);
  if (!releaseLock) return;
  try { await pruneStoredHistory(); }
  finally { await releaseLock(); }
}

async function pruneStoredHistory() {
  const result = await historyRepository.prune();
  for (const key of result.deletedAccountKeys) await deleteArchivedAccount(key);
  if (result.deletedAccounts) topFollowersPriority.invalidate();
  const deletedTopFollowers = await historyRepository.pruneTopFollowers(topFollowersRetentionDays);
  if (result.deletedAccounts || result.deletedSamples) {
    console.log(`History retention pruned ${result.deletedAccounts} accounts and ${result.deletedSamples} samples`);
  }
  if (deletedTopFollowers) console.log(`Top Followers retention pruned ${deletedTopFollowers} scans`);
}

function launchTopFollowersJob(key, username, scan) {
  if (topFollowersExcluded.has(key) || shuttingDown || topFollowersJobs.has(key) || topFollowersQueue.has(key)) return;
  topFollowersQueue.set(key, { username, scan });
  drainTopFollowersQueue();
}

function drainTopFollowersQueue() {
  while (!shuttingDown && topFollowersActive < topFollowersMaxConcurrent && topFollowersQueue.size) {
    const next = topFollowersPriority.next(topFollowersQueue);
    if (!next) return;
    const [key, { username, scan }] = next;
    topFollowersQueue.delete(key);
    startTopFollowersJob(key, username, scan);
  }
}

function startTopFollowersJob(key, username, scan) {
  topFollowersActive += 1;
  let yielded;
  const job = runTopFollowersJobWithLock(key, username, scan)
    .then(result => { yielded = result?.yieldScan; })
    .catch((error) => console.error(`Top Followers scan crashed for ${key}:`, error))
    .finally(() => {
      topFollowersJobs.delete(key);
      topFollowersActive -= 1;
      if (yielded && !shuttingDown) topFollowersQueue.set(key, { username, scan: yielded });
      drainTopFollowersQueue();
    });
  topFollowersJobs.set(key, job);
}

async function runTopFollowersJobWithLock(key, username, scan) {
  const releaseLock = await acquireJobLock(`top-followers:${key}`, 12 * 60 * 60 * 1000);
  if (!releaseLock) return;
  try {
    const latest = await historyRepository.getTopFollowersScan(key);
    if (!latest || latest.scanId !== scan.scanId || latest.status !== "running") return;
    return await runTopFollowersJob(key, username, latest);
  } finally {
    await releaseLock();
  }
}

async function runTopFollowersJob(key, username, initial) {
  let scan = initial;
  try {
    const pageLimit = topFollowersMaxPages;
    // A crash can occur after checkpointing the terminal page but before
    // publishing. Its empty cursor means completion, not a new first page.
    if (scan.pages > 0 && (!scan.cursor || topFollowersHeadComplete(scan))) {
      await historyRepository.completeTopFollowersScan(key, scan.scanId);
      return;
    }
    while (scan.pages < pageLimit) {
      if (shuttingDown) return;
      const page = await withUpstreamSlot(() => fetchTopFollowersProviderPage(username, scan.cursor, 100, scan.userId));
      if (shuttingDown) return;
      if (!page.users.length) {
        if (!scan.pages) throw new Error("top_followers_unavailable");
        await historyRepository.completeTopFollowersScan(key, scan.scanId);
        console.log(`Top Followers scan completed for ${key}: ${scan.scanned} followers across ${scan.pages} pages`);
        return;
      }
      if (page.nextCursor && page.nextCursor === scan.cursor) throw new Error("top_followers_pagination_stalled");
      scan = await historyRepository.appendTopFollowersPage(
        key,
        scan.scanId,
        page.users,
        page.nextCursor,
      );
      if (!scan) return;
      if (!page.nextCursor || topFollowersHeadComplete(scan)) {
        scan = await historyRepository.completeTopFollowersScan(key, scan.scanId);
        console.log(`Top Followers scan completed for ${key}: ${scan?.scanned || 0} followers across ${scan?.pages || 0} pages`);
        return;
      }
      // Large weekly crawls yield regularly so due daily checks can use the
      // remaining shared budget before a single large account consumes it.
      if (scan.pages - initial.pages >= 10 && scan.pages < pageLimit) return { yieldScan: scan };
    }
    throw new Error("top_followers_page_limit_reached");
  } catch (error) {
    if (error instanceof TopFollowersBudgetPause) {
      // Keep this scan running and checkpointed. A later scheduler/client
      // resumes the same cursor after the shared budget or circuit reopens.
      console.log(`Top Followers scan deferred for ${key}: ${error.message} until ${new Date(error.retryAt).toISOString()}`);
      return;
    }
    const code = topFollowersFailureCode(error);
    if (["provider_credit_empty", "provider_key_rejected", "provider_rate_limited"].includes(code)) await topFollowersBudget.pause(code);
    await historyRepository.failTopFollowersScan(key, scan.scanId, code);
    console.warn(`Top Followers scan failed for ${key}: ${code}`);
  }
}

async function runTopFollowersBenchmark() {
  if (topFollowersProvider !== "twitterapis" || topFollowersExcluded.has(topFollowersBenchmarkUsername.toLowerCase()) || topFollowersBenchmarkRunning || shuttingDown || !twitterApisApiKey) return;
  topFollowersBenchmarkRunning = true;
  try {
    await topFollowersBudget.retryBenchmark(topFollowersBenchmarkRetryId);
    topFollowersBenchmarkResult = await benchmarkTopFollowersPageSize({
      budget: topFollowersBudget,
      fetchPage: (cursor, count) => withUpstreamSlot(() => fetchTopFollowersProviderPage(topFollowersBenchmarkUsername, cursor, count)),
    });
    console.log(`Top Followers page-size benchmark: ${JSON.stringify(topFollowersBenchmarkResult)}`);
  } catch (error) {
    console.warn("Top Followers page-size benchmark could not access its budget ledger:", error?.message);
  } finally {
    topFollowersBenchmarkRunning = false;
    if (!shuttingDown && topFollowersBenchmarkResult?.status !== "complete") {
      const dueAt = topFollowersBenchmarkResult?.retryAt || Date.now() + 5 * 60_000;
      const retry = setTimeout(() => runBackground("Top Followers benchmark", runTopFollowersBenchmark), Math.max(1000, dueAt - Date.now() + 1000));
      retry.unref?.();
    }
  }
}

async function fetchTopFollowersProviderPage(username, cursor, count = 100, userId = "") {
  // This is inside the upstream slot, immediately before every paid request.
  // It covers initial scans, scheduled work, resumes, and every replica.
  assertTopFollowersAllowed(topFollowersExcluded, username);
  if (topFollowersProvider === "fxtwitter" && !fxUserId(userId)) {
    throw new Error("followers_identity_required");
  }
  // Reclassify before reservation, including resumes/benchmarks and replicas.
  await topFollowersPriority.refresh();
  await topFollowersBudget.reserve(username, { primary: topFollowersPriority.isPrimary(username) });
  if (process.env.TEST_MOCK_UPSTREAM === "1") {
    if (cursor) return { users: [], nextCursor: "" };
    return {
      users: [
        { id: "42", username: "topfan", name: "Top Fan", followers: 9001, verified: false, avatar: "", mutual: null },
        { id: "43", username: "anotherfan", name: "Another Fan", followers: 8000, verified: true, avatar: "", mutual: true },
      ],
      nextCursor: "",
    };
  }
  try {
    if (topFollowersProvider === "fxtwitter") {
      return await fetchFxFollowersPage({ userId, cursor, count, endpoint: fxFollowersEndpoint });
    }
    return await fetchTwitterApisFollowersPage({ username, cursor, count, apiKey: twitterApisApiKey, endpoint: twitterApisFollowersEndpoint });
  } catch (error) {
    const code = topFollowersFailureCode(error);
    if (["provider_credit_empty", "provider_key_rejected", "provider_rate_limited"].includes(code)) await topFollowersBudget.pause(code);
    throw error;
  }
}

function topFollowersFailureCode(error) {
  if (error instanceof TopFollowersProviderError) {
    if (error.status === 401 || error.status === 403) return "provider_key_rejected";
    if (error.status === 402) return "provider_credit_empty";
    if (error.status === 400) return "invalid_username";
    if (error.status === 404) return "followers_unavailable";
    if (error.status === 429) return "provider_rate_limited";
    return "provider_unavailable";
  }
  return String(error?.message || "scan_failed").slice(0, 160);
}

function topFollowersScanResponse(username, scan) {
  return {
    userName: username,
    source: "bridge",
    scanId: scan.scanId,
    status: scan.status,
    pages: scan.pages,
    scanned: scan.scanned,
    startedAt: scan.startedAt,
    updatedAt: scan.updatedAt,
    completedAt: scan.completedAt,
    fullCompletedAt: scan.fullCompletedAt,
    scanKind: scan.kind,
    provider: scan.provider || "twitterapis",
    ...(scan.error ? { error: scan.error } : {}),
  };
}

function topFollowersSnapshotResponse(username, snapshot, legacyTop) {
  const response = {
    ...topFollowersScanResponse(username, snapshot),
    cachedAt: snapshot.completedAt,
    total: snapshot.total,
  };
  if (legacyTop) response.top = snapshot.followers.slice(0, 5);
  else response.followers = snapshot.followers;
  return response;
}

async function handleUser(input, res, expectedUserId = "") {
  if (typeof expectedUserId !== "string" || (expectedUserId && !/^[0-9]+$/.test(expectedUserId))) {
    return res.status(400).json({ error: "invalid_user_id" });
  }
  const username = cleanUsername(input);
  if (!username) {
    res.status(400).json({ error: "invalid_username" });
    return;
  }

  const candidate = await cache.get(username.toLowerCase());
  const cached = !expectedUserId || candidate?.data?.userId === expectedUserId ? candidate : null;
  if (cached && Date.now() - cached.fetchedAt < cacheTtlMs) {
    res.setHeader("X-Twidget-Cache", "hit");
    setPublicCache(res, 300);
    res.json(profileResponse(await withHistory(cached.data), { fetchedAt: cached.fetchedAt, ttlMs: cacheTtlMs, cacheStatus: "hit" }));
    return;
  }

  try {
    const profile = await fetchProfileLimited(username, expectedUserId);
    // Ordinary profile lookups must not opt users into persistent pooled
    // history. Existing opt-in accounts still receive their daily update.
    await recordHistorySample(profile);
    const fetchedAt = Date.now();
    await cache.set(username.toLowerCase(), { fetchedAt, data: profile }, cacheTtlMs * 2);
    res.setHeader("X-Twidget-Cache", "miss");
    setPublicCache(res, 300);
    res.json(profileResponse(await withHistory(profile), { fetchedAt, ttlMs: cacheTtlMs, cacheStatus: "miss" }));
  } catch (error) {
    console.error(`Failed to fetch ${username}:`, error);
    if (cached) {
      res.setHeader("Warning", '110 - "Response is stale"');
      res.setHeader("X-Twidget-Cache", "stale");
      setPublicCache(res, 60);
      res.json(profileResponse(await withHistory(cached.data), { fetchedAt: cached.fetchedAt, ttlMs: cacheTtlMs, cacheStatus: "stale" }));
      return;
    }
    sendUpstreamFailure(res, "profile_fetch_failed", error);
  }
}

async function fetchProfileLimited(username, expectedUserId = "") {
  const key = `${cleanUsername(username).toLowerCase()}:${expectedUserId}`;
  const existing = profileInFlight.get(key);
  if (existing) return existing;
  const pending = withUpstreamSlot(() => fetchProfile(username, expectedUserId))
    .finally(() => profileInFlight.delete(key));
  profileInFlight.set(key, pending);
  return pending;
}

// FxTwitter is the primary upstream: free, no credentials, and it reports
// verified/protected directly. Rettiwt stays as the fallback for the days
// FxTwitter is down or blocked.
async function fetchProfile(username, expectedUserId = "") {
  if (process.env.TEST_MOCK_UPSTREAM === "1") {
    return { ...mockProfile(username), profileSource: "mock" };
  }
  const id = await resolveFxUserId(username, expectedUserId);
  try {
    return { ...await fetchFxProfile(username, id), profileSource: "fxtwitter" };
  } catch (error) {
    if (error?.message === "profile_identity_mismatch") throw error;
    console.warn(`FxTwitter fetch failed for ${username}, falling back to Rettiwt:`, error?.message ?? error);
  }
  const profile = await fetchRettiwtProfile(username);
  if (id && profile.userId !== id) throw new Error("profile_identity_mismatch");
  return { ...profile, profileSource: "rettiwt" };
}

function mockProfile(username) {
  const clean = cleanUsername(username) || "example";
  return {
    userId: ["example", "renamed"].includes(clean) ? "123456" : String([...clean].reduce((id, char) => id * 31n + BigInt(char.charCodeAt(0)), 1n)),
    fullName: `Mock ${clean}`,
    userName: clean,
    followersCount: 1234,
    followersCountKnown: true,
    followingsCount: 321,
    followingsCountKnown: true,
    statusesCount: 42,
    statusesCountKnown: true,
    likeCount: 99,
    likeCountKnown: true,
    profileImage: "",
    isVerified: false,
    isPrivate: false,
  };
}

async function resolveFxUserId(username, expectedUserId = "") {
  const meta = await historyRepository.getMeta(username.toLowerCase());
  const cachedProfile = await cache.get(username.toLowerCase());
  return fxUserId(expectedUserId, meta.userId, meta.verifiedUserId, cachedProfile?.data?.userId);
}

async function fetchFxProfile(username, expectedUserId = "") {
  if (process.env.TEST_MOCK_UPSTREAM === "1") {
    return mockProfile(username);
  }
  const id = await resolveFxUserId(username, expectedUserId);
  const response = await fetch(fxProfileUrl(username, id, fxApiBaseUrl), {
    headers: { Accept: "application/json", "User-Agent": "TwidgetBridge/0.1" },
    signal: AbortSignal.timeout(10000),
  });
  const json = await response.json().catch(() => ({}));
  if (!response.ok) {
    throw new Error(`FxTwitter ${response.status}: ${stringValue(json.message) || "request failed"}`);
  }
  const user = json.user;
  if (!user || typeof user !== "object") {
    throw new Error(`FxTwitter returned no user (${stringValue(json.message) || "unknown"})`);
  }
  if ((id && String(user.id) !== id) || String(user.screen_name).replace(/^@+/, "").toLowerCase() !== username.toLowerCase()) {
    throw new Error("profile_identity_mismatch");
  }
  return {
    ...profileDetails(user),
    userId: stringValue(user.id),
    fullName: stringValue(user.name) || username,
    userName: (stringValue(user.screen_name) || username).replace(/^@+/, ""),
    followersCount: numberValue(user.followers),
    followersCountKnown: user.followers !== undefined && user.followers !== null,
    followingsCount: numberValue(user.following),
    followingsCountKnown: user.following !== undefined && user.following !== null,
    statusesCount: numberValue(user.statuses ?? user.tweets),
    statusesCountKnown: (user.statuses ?? user.tweets) != null,
    likeCount: numberValue(user.likes),
    likeCountKnown: user.likes !== undefined && user.likes !== null,
    profileImage: highResolutionProfileImageUrl(user.avatar_url),
    isVerified: user.verification && typeof user.verification === "object"
      ? Boolean(user.verification.verified)
      : booleanValue(user.verified),
    isPrivate: user.protected !== undefined ? booleanValue(user.protected) : undefined,
  };
}

async function fetchRettiwtProfile(username) {
  // Guest mode: profile details need no auth, and the account-suspension
  // risk lived entirely in follower enumeration, which is gone.
  const rettiwt = new Rettiwt({ timeout: 10000, maxRetries: 1 });
  const details = await rettiwt.user.details("@" + username);
  if (!details) throw new Error("profile_unavailable");
  const user = typeof details?.toJSON === "function" ? details.toJSON() : details;
  const normalized = { ...normalizeUser(user, username), ...profileDetails(user) };

  if (process.env.X_BEARER_TOKEN && (normalized.isPrivate === undefined || normalized.isVerified === undefined)) {
    try {
      const official = await fetchOfficialXProfile(username);
      return {
        ...normalized,
        isVerified: normalized.isVerified ?? official.isVerified,
        isPrivate: normalized.isPrivate ?? official.isPrivate,
      };
    } catch (error) {
      console.warn(`Official X enrichment failed for ${username}:`, error);
    }
  }

  if (normalized.isPrivate === undefined) {
    const webPrivacy = await fetchWebProfilePrivacy(username);
    if (webPrivacy !== undefined) {
      return { ...normalized, isPrivate: webPrivacy };
    }
  }

  return normalized;
}

async function fetchOfficialXProfile(username) {
  const url = new URL(`https://api.x.com/2/users/by/username/${username}`);
  url.searchParams.set("user.fields", "public_metrics,profile_image_url,verified,verified_type,protected");
  const response = await fetch(url, {
    headers: {
      Authorization: `Bearer ${process.env.X_BEARER_TOKEN}`,
      Accept: "application/json",
    },
    signal: AbortSignal.timeout(10000),
  });
  const json = await response.json().catch(() => ({}));
  if (!response.ok) {
    throw new Error(`X API ${response.status}: ${JSON.stringify(json)}`);
  }
  return normalizeXUser(json.data || {});
}

function normalizeUser(user, fallbackUsername) {
  const verified = firstDefined(
    findDeep(user, ["isVerified", "verified", "blueVerified", "blue_verified", "is_blue_verified"]),
    findDeep(user, ["verifiedType", "verified_type"]),
  );
  const followers = findDeep(user, ["followersCount", "followers_count", "followerCount", "follower_count"]);
  const following = findDeep(user, ["followingsCount", "followingCount", "friends_count", "following_count"]);
  const statuses = findDeep(user, ["statusesCount", "statusCount", "tweetCount", "tweetsCount", "statuses_count"]);
  const likes = findDeep(user, ["likeCount", "likesCount", "favouritesCount", "favoritesCount", "favourites_count", "favorites_count"]);
  return {
    userId: stringValue(firstDefined(user.userId, user.id_str, user.rest_id, user.id)),
    fullName: stringValue(firstDefined(findDeep(user, ["fullName", "name", "displayName", "display_name"]), fallbackUsername)),
    userName: stringValue(firstDefined(findDeep(user, ["userName", "username", "screenName", "screen_name", "handle"]), fallbackUsername)).replace(/^@+/, ""),
    followersCount: numberValue(followers),
    followersCountKnown: followers !== undefined && followers !== null,
    followingsCount: numberValue(following),
    followingsCountKnown: following !== undefined && following !== null,
    statusesCount: numberValue(statuses),
    statusesCountKnown: statuses !== undefined && statuses !== null,
    likeCount: numberValue(likes),
    likeCountKnown: likes !== undefined && likes !== null,
    profileImage: highResolutionProfileImageUrl(findDeep(user, ["profileImage", "profile_image_url_https", "profile_image_url", "avatar", "avatarUrl", "avatar_url", "imageUrl", "image_url"])),
    isVerified: booleanValue(verified),
    isPrivate: booleanValue(findDeep(user, ["isPrivate", "private", "protected", "isProtected", "is_protected", "protectedProfile"])),
  };
}

async function exchangeXCode({ code, redirectUri, verifier }) {
  if (!code) throw new Error("Missing OAuth code");
  const clientId = process.env.X_CLIENT_ID;
  const clientSecret = process.env.X_CLIENT_SECRET || "";
  const body = new URLSearchParams();
  body.set("grant_type", "authorization_code");
  body.set("code", code);
  body.set("redirect_uri", redirectUri);
  body.set("code_verifier", verifier);
  if (!clientSecret) body.set("client_id", clientId);

  const headers = {
    "Content-Type": "application/x-www-form-urlencoded",
  };
  if (clientSecret) {
    headers.Authorization = `Basic ${Buffer.from(`${clientId}:${clientSecret}`).toString("base64")}`;
  }

  const response = await fetch("https://api.x.com/2/oauth2/token", {
    method: "POST",
    headers,
    body,
    signal: AbortSignal.timeout(10000),
  });
  const json = await response.json().catch(() => ({}));
  if (!response.ok) {
    throw new Error(`Token exchange failed: ${response.status} ${JSON.stringify(json)}`);
  }
  return json;
}

async function fetchXMe(accessToken) {
  const response = await fetch("https://api.x.com/2/users/me?user.fields=public_metrics,profile_image_url,verified,verified_type,protected", {
    headers: { Authorization: `Bearer ${accessToken}` },
    signal: AbortSignal.timeout(10000),
  });
  const json = await response.json().catch(() => ({}));
  if (!response.ok) {
    throw new Error(`User lookup failed: ${response.status} ${JSON.stringify(json)}`);
  }
  return normalizeXUser(json.data || {});
}

function normalizeXUser(user) {
  const metrics = user.public_metrics || {};
  const normalized = {
    userId: stringValue(user.id),
    fullName: stringValue(user.name || user.username),
    userName: stringValue(user.username).replace(/^@+/, ""),
    followersCount: numberValue(metrics.followers_count),
    followersCountKnown: metrics.followers_count !== undefined && metrics.followers_count !== null,
    followingsCount: numberValue(metrics.following_count),
    followingsCountKnown: metrics.following_count !== undefined && metrics.following_count !== null,
    statusesCount: numberValue(metrics.tweet_count),
    statusesCountKnown: metrics.tweet_count !== undefined && metrics.tweet_count !== null,
    // X user public_metrics has no profile-wide likes count. Omit it rather
    // than returning a fabricated zero.
    likeCount: undefined,
    likeCountKnown: false,
    profileImage: highResolutionProfileImageUrl(user.profile_image_url),
    isVerified: user.verified !== undefined || user.verified_type !== undefined
      ? Boolean(booleanValue(user.verified) || verifiedTypeValue(user.verified_type))
      : undefined,
    isPrivate: user.protected !== undefined ? booleanValue(user.protected) : undefined,
  };
  return Object.fromEntries(Object.entries(normalized).filter(([, value]) => value !== undefined));
}

async function withHistory(profile) {
  const username = cleanUsername(profile.userName);
  const meta = await historyRepository.getMeta(username.toLowerCase());
  const owned = Boolean(profile.userId && meta.userId === profile.userId);
  const verified = !meta.userId && profile.userId && meta.verifiedUserId === profile.userId;
  return {
    ...profile,
    syncedAt: Date.now(),
    followerContext: await followerContext(),
    historyUserId: owned ? meta.userId : verified ? meta.verifiedUserId : "",
    // Keep legacy handle-keyed history available to older clients without
    // asserting ownership. ID-aware clients still require historyUserId.
    history: owned ? await historyFor(username) : verified ? meta.verifiedHistory || [] : !meta.userId ? await historyFor(username) : [],
  };
}

async function withAnalyticsObservation(key, run) {
  const controller = new AbortController();
  const observations = analyticsObservations.get(key) || new Set();
  analyticsObservations.set(key, observations);
  observations.add(controller);
  try { return await run(controller.signal); }
  finally {
    observations.delete(controller);
    if (!observations.size) analyticsObservations.delete(key);
  }
}

function invalidateAnalytics(key, reason = "analytics_archive_invalidated") {
  for (const observation of analyticsObservations.get(key) || []) observation.abort(new Error(reason));
}

async function clearAccountCaches(key) {
  await Promise.all([cache.delete(key), analyticsCache.delete(key)]);
}

async function deleteArchivedAccount(key, reason) {
  invalidateAnalytics(key, reason);
  await analyticsArchive.deleteAccount(key);
  await clearAccountCaches(key);
}

async function deleteAccountData(key, reason) {
  invalidateAnalytics(key, reason);
  await historyRepository.deleteAccount(key);
  await deleteArchivedAccount(key, reason);
}

async function recordHistorySample(profile, { allowNew = false } = {}) {
  const username = cleanUsername(profile.userName);
  if (!username) return [];
  const key = username.toLowerCase();
  if (profile.isPrivate === true) {
    await deleteAccountData(key, "private_account_not_pooled");
    await cache.set(key, { fetchedAt: Date.now(), data: profile }, cacheTtlMs * 2);
    return [];
  }
  if (!allowNew && !(await historyRepository.hasAccount(key))) return [];
  if (allowNew) {
    const registered = await historyRepository.registerAccount(
      key,
      [historySampleFor(profile, Date.now())],
      maxHistoryAccounts,
      profile.userId,
    );
    return registered ? historyRepository.getHistory(key) : null;
  }
  const meta = await historyRepository.getMeta(key);
  if (meta.userId && meta.userId !== profile.userId) return [];
  if (!meta.userId && profile.userId) {
    await historyRepository.storeVerifiedHistory(key, profile.userId,
      [historySampleFor(profile, Date.now())], { verifyIdentity: true });
  }
  return storeSamples(key, [historySampleFor(profile, Date.now())], { touchAccess: false, expectedUserId: profile.userId || "" });
}

// Merge new samples into an account's history, one per calendar day. New
// samples win by default; preferExisting keeps recorded daily closes intact
// when merging coarser data such as Wayback anchors.
async function storeSamples(key, samples, { preferExisting = false, touchAccess = true, expectedUserId } = {}) {
  return historyRepository.storeSamples(key, samples, { preferExisting, touchAccess, requireExisting: true, expectedUserId });
}

async function historyFor(username, { touch = false } = {}) {
  const key = cleanUsername(username).toLowerCase();
  return historyRepository.getHistory(key, { touch });
}

function historySampleFor(profile, now) {
  const ts = startOfDay(now);
  return {
    dayLabel: dayLabel(ts),
    followers: numberValue(profile.followersCount),
    followersKnown: profileMetricKnown(profile, "followersCount"),
    following: numberValue(profile.followingsCount),
    followingKnown: profileMetricKnown(profile, "followingsCount"),
    posts: numberValue(profile.statusesCount),
    postsKnown: profileMetricKnown(profile, "statusesCount"),
    likes: numberValue(profile.likeCount),
    likesKnown: profileMetricKnown(profile, "likeCount"),
    ts,
    src: "live",
  };
}

function profileMetricKnown(profile, field) {
  const explicit = profile[`${field}Known`];
  if (typeof explicit === "boolean") return explicit;
  return Object.hasOwn(profile, field) && profile[field] !== undefined && profile[field] !== null;
}

function startOfDay(value) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return 0;
  return Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate());
}

function dayLabel(ts) {
  return new Intl.DateTimeFormat("en-US", { month: "short", day: "numeric", timeZone: "UTC" }).format(new Date(ts));
}

// ---- Wayback Machine backfill -------------------------------------------
// archive.org snapshots of profile pages are real, dated follower counts.
// Fetched once per account (marker in historyStore.meta), fire-and-forget.

const waybackInFlight = new Set();

async function backfillFromWayback(username) {
  const key = cleanUsername(username).toLowerCase();
  if (shuttingDown || !waybackEnabled || !key || waybackInFlight.has(key) ||
      waybackInFlight.size >= maxWaybackConcurrent) return;
  waybackInFlight.add(key);
  let releaseLock;
  try {
    releaseLock = await acquireJobLock(`wayback:${key}`, 10 * 60 * 1000);
    if (!releaseLock || shuttingDown) return;
    if (!(await historyRepository.hasAccount(key))) return;
    const existingMeta = await historyRepository.getMeta(key);
    if (existingMeta.waybackAt) return;
    const samples = [];
    try {
      const snapshots = await waybackSnapshots(key);
      for (const [timestamp, original] of snapshots) {
        if (shuttingDown) return;
        const sample = await waybackSample(timestamp, original);
        if (sample) samples.push(sample);
        await waitDuringJob(500);
      }
      if (shuttingDown) return;
      if (samples.length) await storeSamples(key, samples, {
        preferExisting: true, touchAccess: false, expectedUserId: existingMeta.userId || "",
      });
      console.log(`Wayback backfill for ${key}: ${samples.length} of ${snapshots.length} snapshots usable`);
    } catch (error) {
      console.warn(`Wayback backfill fetch failed for ${key}:`, error);
      samples.length = 0;
    }
    if (!shuttingDown) await historyRepository.patchMeta(key, { waybackAt: Date.now(), waybackSamples: samples.length });
  } catch (error) {
    console.warn(`Wayback backfill failed for ${key}:`, error);
  } finally {
    await releaseLock?.();
    waybackInFlight.delete(key);
  }
}

async function waybackSnapshots(username) {
  const rows = [];
  for (const domain of ["twitter.com", "x.com"]) {
    if (shuttingDown) break;
    const url = new URL("https://web.archive.org/cdx/search/cdx");
    url.searchParams.set("url", `${domain}/${username}`);
    url.searchParams.set("output", "json");
    url.searchParams.set("fl", "timestamp,original");
    url.searchParams.set("filter", "statuscode:200");
    url.searchParams.set("collapse", "timestamp:6");
    // x.com only exists since mid-2023; bounding the scan keeps CDX fast.
    if (domain === "x.com") url.searchParams.set("from", "20230601");
    try {
      const response = await fetch(url, {
        headers: { "User-Agent": "TwidgetBridge/0.1" },
        signal: AbortSignal.timeout(15000),
      });
      if (!response.ok) continue;
      const json = await response.json();
      if (Array.isArray(json)) rows.push(...json.slice(1));
    } catch (error) {
      console.warn(`Wayback CDX lookup failed for ${domain}/${username}:`, error);
    }
  }
  rows.sort((left, right) => String(left[0]).localeCompare(String(right[0])));
  return spreadEvenly(rows, waybackMaxSnapshots);
}

function spreadEvenly(rows, max) {
  if (rows.length <= max) return rows;
  if (max === 1) return rows.slice(-1);
  const picked = [];
  for (let index = 0; index < max; index += 1) {
    picked.push(rows[Math.round((index * (rows.length - 1)) / (max - 1))]);
  }
  return [...new Set(picked)];
}

async function waybackSample(timestamp, original) {
  const ts = waybackDayTs(timestamp);
  if (!ts || ts >= startOfDay(Date.now())) return null;
  try {
    // id_ serves the original captured bytes without the Wayback toolbar.
    const response = await fetch(`https://web.archive.org/web/${timestamp}id_/${original}`, {
      headers: { "User-Agent": "TwidgetBridge/0.1" },
      signal: AbortSignal.timeout(15000),
    });
    if (!response.ok) return null;
    const html = await response.text();
    const followers = matchOptionalCount(html, [
      /"followers_count"\s*:\s*(\d+)/,
      /followers_count&quot;\s*:\s*(\d+)/,
      /ProfileNav-item--followers[\s\S]{0,600}?data-count="(\d+)"/,
      /data-nav="followers"[\s\S]{0,300}?title="([\d.,  ]+)\s+Follower/i,
      /title="([\d.,  ]+)\s+Followers?"/i,
    ]);
    if (followers === null) return null;
    const following = matchOptionalCount(html, [
      /"friends_count"\s*:\s*(\d+)/,
      /friends_count&quot;\s*:\s*(\d+)/,
    ]);
    const posts = matchOptionalCount(html, [
      /"statuses_count"\s*:\s*(\d+)/,
      /statuses_count&quot;\s*:\s*(\d+)/,
    ]);
    const likes = matchOptionalCount(html, [
      /"favourites_count"\s*:\s*(\d+)/,
      /favourites_count&quot;\s*:\s*(\d+)/,
    ]);
    return {
      dayLabel: dayLabel(ts),
      followers,
      followersKnown: true,
      following: following ?? 0,
      followingKnown: following !== null,
      posts: posts ?? 0,
      postsKnown: posts !== null,
      likes: likes ?? 0,
      likesKnown: likes !== null,
      ts,
      src: "wayback",
      est: true,
    };
  } catch (error) {
    console.warn(`Wayback snapshot fetch failed (${timestamp}):`, error);
    return null;
  }
}

function waybackDayTs(timestamp) {
  const match = /^(\d{4})(\d{2})(\d{2})/.exec(String(timestamp));
  if (!match) return 0;
  const time = Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3]));
  return Number.isNaN(time) ? 0 : time;
}

function matchOptionalCount(html, patterns) {
  for (const pattern of patterns) {
    const match = pattern.exec(html);
    if (!match) continue;
    const value = Number(String(match[1]).replace(/\D/g, ""));
    if (Number.isFinite(value) && value >= 0) return value;
  }
  return null;
}

async function fetchWebProfilePrivacy(username) {
  try {
    const response = await fetch(`https://x.com/${encodeURIComponent(username)}`, {
      headers: {
        Accept: "text/html",
        "User-Agent": "Mozilla/5.0 TwidgetBridge/0.1",
      },
      signal: AbortSignal.timeout(4000),
    });
    if (!response.ok) return undefined;
    const body = (await response.text()).toLowerCase();
    return body.includes("these posts are protected") ||
      body.includes("only approved followers can see");
  } catch (error) {
    console.warn(`X web privacy check failed for ${username}:`, error);
    return undefined;
  }
}

function xRedirectUri(req) {
  const configured = String(process.env.X_CALLBACK_URL || "").trim();
  if (configured) return configured;
  throw new Error("X_CALLBACK_URL is required when X OAuth is enabled");
}

function validReturnUri(value) {
  const uri = String(value || "");
  const allowed = String(process.env.TWIDGET_ANDROID_RETURN_URI || "twidget://oauth/x");
  return uri === allowed ? uri : "";
}

function returnUrl(returnUri, params) {
  const url = new URL(returnUri);
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== "") {
      url.searchParams.set(key, String(value));
    }
  });
  return url.toString();
}

function cleanupOAuthMaps() {
  const ttl = 15 * 60 * 1000;
  const now = Date.now();
  for (const [key, value] of oauthStates) {
    if (now - value.createdAt > ttl) oauthStates.delete(key);
  }
  for (const [key, value] of oauthSessions) {
    if (now - value.createdAt > ttl) oauthSessions.delete(key);
  }
}

function requireTopFollowersPublisher(req, res, next) {
  if (!topFollowersPublishToken) {
    res.status(404).json({ error: "not_found" });
    return;
  }
  if (!tokenMatches(requestToken(req), topFollowersPublishToken)) {
    res.setHeader("WWW-Authenticate", "Bearer");
    res.status(401).json({ error: "unauthorized" });
    return;
  }
  next();
}

async function takeHistoryRegistrationSlot() {
  const result = await historyRegistrationLimiter.take("all");
  return !result.capacityReached && result.count <= historyRegistrationsPerHour;
}

function sendIdentityConflict(res, error) {
  if (error?.message !== "profile_identity_mismatch") return false;
  res.status(409).json({ error: error.message });
  return true;
}

function sendHistoryPolicyFailure(res, error) {
  const code = error?.message;
  const status = {
    private_account_not_pooled: 403,
    history_capacity_reached: 503,
    history_registration_limited: 429,
    analytics_archive_invalidated: 409,
  }[code];
  if (!Number.isInteger(status)) return false;
  if (status === 429) res.setHeader("Retry-After", "3600");
  res.status(status).json({ error: code });
  return true;
}

function sendUpstreamFailure(res, code, error) {
  if (sendHistoryPolicyFailure(res, error)) return;
  if (error instanceof ServiceBusyError) {
    res.setHeader("Retry-After", "5");
    res.status(503).json({ error: "service_busy" });
    return;
  }
  res.status(502).json({ error: code });
}

function setPublicCache(res, sharedSeconds) {
  if (bridgeApiToken) return;
  res.setHeader(
    "Cache-Control",
    `public, max-age=30, s-maxage=${sharedSeconds}, stale-while-revalidate=${sharedSeconds}`,
  );
}

async function connectRedis(url) {
  if (!url) return null;
  const client = createRedisClient({
    url,
    disableOfflineQueue: true,
    socket: {
      connectTimeout: envInteger("REDIS_CONNECT_TIMEOUT_MS", 3000, 250, 30000),
      reconnectStrategy: (retries) => Math.min(100 * 2 ** Math.min(retries, 5), 3000),
    },
  });
  client.on("error", (error) => console.warn("Redis connection error:", error?.message || error));
  await client.connect();
  console.log("Shared rate limits and response caches use Redis");
  return client;
}

async function createHistoryRepository() {
  let repository;
  if (historyBackend === "postgres") {
    const connectionString = String(process.env.HISTORY_DATABASE_URL || "").trim();
    if (!connectionString) throw new Error("HISTORY_DATABASE_URL is required when HISTORY_BACKEND=postgres");
    const pool = new Pool({
      connectionString,
      max: envInteger("HISTORY_DATABASE_POOL_MAX", 10, 1, 50),
      connectionTimeoutMillis: envInteger("HISTORY_DATABASE_CONNECT_TIMEOUT_MS", 5000, 250, 30000),
      idleTimeoutMillis: envInteger("HISTORY_DATABASE_IDLE_TIMEOUT_MS", 30000, 1000, 300000),
      statement_timeout: envInteger("HISTORY_DATABASE_STATEMENT_TIMEOUT_MS", 10000, 1000, 60000),
      application_name: "twidget-bridge",
    });
    pool.on("error", (error) => console.error("PostgreSQL pool error:", error));
    repository = new PostgresHistoryRepository({
      pool,
      maxHistoryDays,
      sampleRetentionDays: historySampleRetentionDays,
      inactiveAccountDays: historyInactiveAccountDays,
    });
  } else if (historyBackend === "json") {
    repository = new LocalHistoryRepository({
      filePath: historyStorePath,
      maxHistoryDays,
      sampleRetentionDays: historySampleRetentionDays,
      inactiveAccountDays: historyInactiveAccountDays,
    });
  } else {
    throw new Error(`Unsupported HISTORY_BACKEND: ${historyBackend}`);
  }
  await repository.initialize();
  console.log(`History backend: ${repository.backendName()}`);
  return repository;
}

async function acquireJobLock(name, ttlMs) {
  if (shuttingDown) return null;
  if (!redisClient) return async () => {};
  const key = `twidget:lock:${name}`;
  const token = base64Url(crypto.randomBytes(18));
  try {
    const acquired = await redisClient.set(key, token, { NX: true, PX: Math.max(1000, Math.trunc(ttlMs)) });
    if (acquired !== "OK") return null;
  } catch (error) {
    console.warn(`Unable to acquire ${name} lock:`, error?.message || error);
    return null;
  }
  let pendingRelease;
  const release = () => pendingRelease ??= releaseRedisLock();
  activeJobLocks.add(release);
  return release;

  async function releaseRedisLock() {
    try {
      await redisClient.eval(
        "if redis.call('GET',KEYS[1])==ARGV[1] then return redis.call('DEL',KEYS[1]) else return 0 end",
        { keys: [key], arguments: [token] },
      );
    } catch (error) {
      console.warn(`Unable to release ${name} lock:`, error?.message || error);
      // A shutdown retry may still free the token if Redis recovered.
      pendingRelease = undefined;
      return;
    }
    activeJobLocks.delete(release);
  }
}

function envInteger(name, fallback, min, max) {
  const raw = process.env[name];
  if (raw === undefined || raw === "") return fallback;
  const parsed = Number(raw);
  return Number.isSafeInteger(parsed) && parsed >= min && parsed <= max ? parsed : fallback;
}

function queryInteger(value, fallback, min, max) {
  if (value === undefined || value === "") return fallback;
  if (typeof value !== "string" || !/^\d+$/.test(value)) return null;
  const parsed = Number(value);
  return Number.isSafeInteger(parsed) && parsed >= min && parsed <= max ? parsed : null;
}

function base64Url(buffer) {
  return buffer.toString("base64").replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function cleanUsername(value) {
  const username = String(value || "").trim().replace(/^@+/, "");
  return /^[A-Za-z0-9_]{1,15}$/.test(username) ? username : "";
}

function stringValue(value) {
  return typeof value === "string" ? value : "";
}

function firstDefined(...values) {
  return values.find((value) => value !== undefined && value !== null);
}

function findDeep(value, keys, depth = 0) {
  if (!value || typeof value !== "object" || depth > 4) return undefined;
  for (const key of keys) {
    if (value[key] !== undefined && value[key] !== null && value[key] !== "") return value[key];
  }
  for (const child of Object.values(value)) {
    if (Array.isArray(child)) {
      for (const item of child) {
        const found = findDeep(item, keys, depth + 1);
        if (found !== undefined) return found;
      }
    } else if (child && typeof child === "object") {
      const found = findDeep(child, keys, depth + 1);
      if (found !== undefined) return found;
    }
  }
  return undefined;
}

function highResolutionProfileImageUrl(value) {
  return stringValue(value)
    .trim()
    .replace(/_normal(?=\.[A-Za-z0-9]+(?:\?|$))/, "_400x400")
    .replace(/([?&]name=)normal(?=(&|$))/, "$1400x400");
}

function numberValue(value) {
  if (typeof value === "number" && Number.isFinite(value)) return Math.max(0, Math.trunc(value));
  if (typeof value === "string") {
    const parsed = Number.parseInt(value.replace(/[^\d]/g, ""), 10);
    return Number.isFinite(parsed) ? parsed : 0;
  }
  return 0;
}

function booleanValue(value) {
  if (typeof value === "boolean") return value;
  if (typeof value === "number") return value !== 0;
  if (typeof value === "string") {
    const normalized = value.toLowerCase();
    if (["true", "1", "yes", "blue", "business", "government"].includes(normalized)) return true;
    if (["false", "0", "no", "none"].includes(normalized)) return false;
  }
  return undefined;
}

function verifiedTypeValue(value) {
  const normalized = stringValue(value).toLowerCase();
  if (!normalized) return undefined;
  return ["blue", "business", "government"].includes(normalized);
}
