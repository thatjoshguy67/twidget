import { Rettiwt } from "rettiwt-api";
import { fxProfileUrl } from "./fx-profile.js";
import { profileDetails } from "./profile-contract.js";

const validCount = n => Number.isSafeInteger(n) && n >= 0;
const validId = id => typeof id === "string" && /^[1-9][0-9]{0,19}$/.test(id);
const validHandle = name => typeof name === "string" && /^[A-Za-z0-9_]{1,15}$/.test(name);

// No shared history, stored credentials from the device, or cached owner hints.
// A null result means missing. Exceptions mean the provider could not tell us.
async function readUser(fetchImpl, url, headers = {}) {
  const response = await fetchImpl(url, {
    headers: { Accept: "application/json", "User-Agent": "Twidget Bridge", ...headers },
    signal: AbortSignal.timeout(4000), redirect: "error",
  });
  if (response.status === 404) return null;
  if (!response.ok) throw new Error("provider_unavailable");
  const { user } = await response.json();
  if (!user || user.unavailable) throw new Error("profile_unavailable");
  return user;
}

async function guest(username) {
  // The library interprets bare digit-only handles as IDs.
  const client = new Rettiwt({ timeout: 4000, maxRetries: 1 });
  return client.user.details("@" + username);
}

export function onboardingLookup({ fxBaseUrl, apiKey, reservePaid, fetchImpl = fetch, getGuest = guest }) {
  const inFlight = new Map();

  async function lookup(username) {
    const providers = [
      ["rettiwt", async () => {
        const u = await getGuest(username);
        if (!u) return null;
        return { user: u, handle: u.userName, followers: u.followersCount, following: u.followingsCount,
          posts: u.statusesCount, likes: u.likeCount, name: u.fullName, image: u.profileImage,
          verified: u.isVerified, protected: u.raw?.privacy?.protected ?? u.raw?.legacy?.protected };
      }],
      ["fxtwitter", async () => {
        const u = await readUser(fetchImpl, fxProfileUrl(username, "", fxBaseUrl));
        if (!u) return null;
        return { user: u, handle: u.screen_name, followers: u.followers, following: u.following,
          posts: u.statuses ?? u.tweets, likes: u.likes, name: u.name, image: u.avatar_url,
          verified: u.verification?.verified ?? u.verified, protected: u.protected };
      }],
    ];
    if (apiKey) providers.push(["twitterapis", async () => {
      if (!await reservePaid()) throw new Error("budget_exhausted");
      const url = new URL("https://api.twitterapis.com/twitter/user/info");
      url.searchParams.set("username", username);
      const u = await readUser(fetchImpl, url, { Authorization: "Bearer " + apiKey });
      if (!u) return null;
      return { user: u, handle: u.username, followers: u.followers_count, following: u.following_count,
        posts: u.tweet_count, likes: u.favourites_count, name: u.name, image: u.profile_image_url,
        verified: u.is_blue_verified ?? u.verified, protected: u.protected };
    }]);

    let allMissing = true;
    let owner;
    for (const [source, read] of providers) {
      let p;
      try {
        p = await read();
      } catch {
        allMissing = false;
        continue;
      }
      if (!p) continue;
      allMissing = false;
      const id = p.user.id;
      if (!validHandle(p.handle)) continue;
      if (p.handle.toLowerCase() !== username || (owner && validId(id) && id !== owner)) {
        throw new Error("profile_identity_mismatch");
      }
      if (!validId(id)) continue;
      owner = id;
      if (![p.followers, p.following, p.posts].every(validCount)) continue;
      return {
        ...profileDetails(p.user), profileSource: source, userName: p.handle, userId: id,
        fullName: typeof p.name === "string" && p.name.trim() ? p.name : p.handle,
        profileImage: typeof p.image === "string" && p.image.startsWith("https://pbs.twimg.com/") ? p.image : "",
        isVerified: typeof p.verified === "boolean" ? p.verified : undefined,
        isPrivate: typeof p.protected === "boolean" ? p.protected : undefined,
        followersCount: p.followers, followersCountKnown: true,
        followingsCount: p.following, followingsCountKnown: true,
        statusesCount: p.posts, statusesCountKnown: true,
        likeCount: validCount(p.likes) ? p.likes : undefined, likeCountKnown: validCount(p.likes),
      };
    }
    if (allMissing) return null;
    throw new Error("profile_unavailable");
  }

  return async handle => {
    if (!validHandle(handle)) throw new Error("invalid_username");
    const key = handle.toLowerCase();
    if (!inFlight.has(key)) inFlight.set(key, lookup(key).finally(() => inFlight.delete(key)));
    return inFlight.get(key);
  };
}
