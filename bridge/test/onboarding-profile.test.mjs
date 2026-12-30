import assert from "node:assert/strict";
import test from "node:test";
import { setTimeout as delay } from "node:timers/promises";
import { onboardingLookup } from "../src/onboarding-profile.js";

const id = "1806359170830172162";
const guest = { id, userName: "Example", followersCount: 10, followingsCount: 4, statusesCount: 0 };
const fx = { id, screen_name: "Example", followers: 10, following: 4, tweets: 0 };
const paid = { id, username: "Example", followers_count: 10, following_count: 4, tweet_count: 0,
  favourites_count: 15, protected: false, name: "Profile", profile_image_url: "https://pbs.twimg.com/a.jpg" };

function fixture({ first = guest, second = fx, third = paid, key = "test-key", budget = true, fxDelay = 0 } = {}) {
  const calls = [];
  const failures = [];
  function result(value) {
    if (value instanceof Error) throw value;
    return value;
  }
  const check = onboardingLookup({
    apiKey: key,
    onFailure: outcomes => failures.push(outcomes),
    getGuest: async name => { calls.push("guest:" + name); return result(first); },
    reservePaid: async () => { calls.push("reserve"); return result(budget); },
    fetchImpl: async (url, { headers, signal }) => {
      calls.push(url.host);
      const isFx = url.host === "api.fxtwitter.com";
      if (isFx) {
        if (fxDelay) await delay(fxDelay, undefined, { signal });
        assert.equal(headers.Authorization, undefined);
        assert.equal(url.pathname, "/2/profile/example");
      } else {
        assert.equal(headers.Authorization, "Bearer test-key");
        assert.equal(url.href, "https://api.twitterapis.com/twitter/user/info?username=example");
      }
      const value = result(isFx ? second : third);
      if (typeof value === "number") return new Response(null, { status: value });
      return Response.json({ user: value });
    },
  });
  return { lookup: async handle => (await check(handle)).profile, calls, failures };
}

test("guest profile is sufficient, with no fabricated privacy or like count", async () => {
  const { lookup, calls } = fixture();
  const p = await lookup("EXAMPLE");
  assert.deepEqual(calls, ["guest:example"]);
  assert.equal(p.profileSource, "rettiwt");
  assert.equal(p.userId, id);
  assert.equal(p.statusesCount, 0);
  assert.equal(p.statusesCountKnown, true);
  assert.equal(p.likeCountKnown, false);
  assert.equal(p.isPrivate, undefined);
  assert.equal((await fixture({ first: { ...guest, raw: { privacy: { protected: true } } } }).lookup("example")).isPrivate, true);
});

test("guest errors, absent or incomplete profiles all try FxTwitter before any spend", async () => {
  for (const first of [new Error("unknown"), null, {}, { ...guest, id: 123 }, { ...guest, userName: "" },
    ...[undefined, null, -1, 1.2, "9", false].map(followersCount => ({ ...guest, followersCount }))]) {
    const { lookup, calls } = fixture({ first });
    assert.equal((await lookup("example")).profileSource, "fxtwitter");
    assert.deepEqual(calls, ["guest:example", "api.fxtwitter.com"]);
  }
});

test("TwitterAPIs handles outages, false 404s, rate limits and incomplete FxTwitter profiles", async () => {
  for (const second of [new Error("timeout"), 404, 429, 503, { ...fx, tweets: null }]) {
    const { lookup, calls } = fixture({ first: null, second });
    const p = await lookup("example");
    assert.deepEqual(calls, ["guest:example", "api.fxtwitter.com", "reserve", "api.twitterapis.com"]);
    assert.equal(p.profileSource, "twitterapis");
    assert.equal(p.userId, id);
    assert.equal(p.likeCount, 15);
    assert.equal(p.isPrivate, false);
    assert.equal(p.statusesCount, 0);
  }
});

test("fail closed on conflicting identities even when counts are missing", async () => {
  for (const options of [{ first: { ...guest, userName: "different" } },
    { first: { ...guest, followersCount: null }, second: { ...fx, id: "999" } },
    { first: null, second: 404, third: { ...paid, username: "other" } }]) {
    await assert.rejects(fixture(options).lookup("example"), /profile_identity_mismatch/);
  }
});

test("no paid call without a key or budget, including limiter failures", async () => {
  for (const options of [{ key: "" }, { budget: false }, { budget: new Error("offline") }]) {
    const { lookup, calls } = fixture({ first: null, second: 503, ...options });
    await assert.rejects(lookup("example"), /profile_unavailable/);
    assert.ok(!calls.includes("api.twitterapis.com"));
  }
});

test("only consistent missing results produce a not-found response", async () => {
  assert.equal(await fixture({ first: null, second: 404, third: 404 }).lookup("example"), null);
  for (const third of [503, {}, { ...paid, unavailable: true }, { ...paid, tweet_count: null }]) {
    await assert.rejects(fixture({ first: null, second: 404, third }).lookup("example"), /profile_unavailable/);
  }
  await assert.rejects(fixture({ first: new Error("timeout"), second: 404, third: 404 }).lookup("example"), /profile_unavailable/);
});

test("a five-second FxTwitter 404 still counts toward a confirmed miss", async () => {
  const { lookup, failures } = fixture({ first: null, second: 404, fxDelay: 5000, third: 404 });
  assert.equal(await lookup("example"), null);
  assert.deepEqual(failures, [{ rettiwt: "missing", fxtwitter: "missing", twitterapis: "missing" }]);
});

test("diagnostics distinguish a timeout from a miss without exposing provider errors", async () => {
  const timeout = new DOMException("sensitive request URL", "TimeoutError");
  const mixed = fixture({ first: null, second: timeout, third: 404 });
  await assert.rejects(mixed.lookup("example"), /profile_unavailable/);
  assert.deepEqual(mixed.failures, [{ rettiwt: "missing", fxtwitter: "timeout", twitterapis: "missing" }]);
  const offline = fixture({ first: new Error("sensitive handle"), second: 429, budget: false });
  await assert.rejects(offline.lookup("example"), /profile_unavailable/);
  assert.deepEqual(offline.failures, [{ rettiwt: "unavailable", fxtwitter: 429, twitterapis: "budget_exhausted" }]);
});

test("coalesce concurrent attempts by handle and discard completed results", async () => {
  const { lookup, calls } = fixture({ first: null, second: 404 });
  await assert.rejects(lookup("https://x.com/example"), /invalid_username/);
  assert.deepEqual(calls, []);
  await Promise.all([lookup("example"), lookup("Example")]);
  assert.equal(calls.filter(k => k === "reserve").length, 1);
  await lookup("example");
  assert.equal(calls.filter(k => k === "reserve").length, 2);
});

function people({ first = null, infoStatus = 404, budget = 2, searchStatus = 200, users = [], key = "key" } = {}) {
  const requests = [];
  const check = onboardingLookup({
    apiKey: key, getGuest: async () => first, reservePaid: async () => budget-- > 0,
    fetchImpl: async (url, { headers, redirect }) => {
      if (url.hostname === "api.fxtwitter.com") return new Response(null, { status: 404 });
      if (url.pathname === "/twitter/user/info") return new Response(null, { status: infoStatus });
      requests.push([url.href, headers.Authorization, redirect]);
      if (users instanceof Error) throw users;
      return Response.json({ users }, { status: searchStatus });
    },
  });
  return { check, requests };
}

test("one People search per concurrent miss returns only ranked identities and safe avatars", async () => {
  const { check, requests } = people({ users: [
    { id, username: "Example", name: "Example Name", bio: "not returned", profile_image_url: "https://pbs.twimg.com/a.png" },
    { id, username: "exampel" }, { id, username: "not valid" }, null, { username: "no_id" },
    { id: "124", username: "Exampel2", profile_image_url: "https://pbs.twimg.com.evil.test/a" },
  ] });
  const [a, b, legacy] = await Promise.all([check("Exampel", true), check("exampel", true), check("exampel")]);
  assert.deepEqual(a, { profile: null, suggestions: [
    { id, username: "Example", name: "Example Name", avatar: "https://pbs.twimg.com/a.png" },
    { id: "124", username: "Exampel2", name: "Exampel2", avatar: "" },
  ] });
  assert.deepEqual(b, a);
  assert.deepEqual(legacy, { profile: null });
  assert.deepEqual(requests, [[
    "https://api.twitterapis.com/twitter/user/search?query=exampel&fields=username%2Cid%2Cname%2Cprofile_image_url%2Cprofile_image_url_https&count=20", "Bearer key", "error",
  ]]);
});

test("skip People search for success, short input, older clients, no key, depleted budget and uncertainty", async () => {
  for (const [options, name, enabled] of [[{ first: guest }, "example", true], [{}, "abcd", true],
    [{}, "example", false], [{ key: "" }, "example", true], [{ budget: 1 }, "example", true]]) {
    const { check, requests } = people(options);
    const result = await check(name, enabled);
    assert.equal(result.profile?.userId ?? null, options.first?.id ?? null);
    assert.deepEqual(requests, []);
  }
  const { check, requests } = people({ infoStatus: 503 });
  await assert.rejects(check("example", true), /profile_unavailable/);
  assert.deepEqual(requests, []);
});

test("search failures preserve the missing result", async () => {
  for (const options of [{ searchStatus: 429 }, { users: new Error("offline") }, { users: {} }]) {
    const { check, requests } = people(options);
    assert.deepEqual(await check("example", true), { profile: null, suggestions: [] });
    assert.equal(requests.length, 1);
  }
});
