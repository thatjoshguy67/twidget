import fs from "node:fs/promises";
import path from "node:path";

const TABLE = "twidget_analytics_archive";

// Retains the latest observation of each post, ordered by its creation date.
export class AnalyticsArchive {
  constructor(repository, { maxAccounts = 250, maxPosts = 2000 } = {}) {
    this.pool = repository.pool;
    this.path = `${repository.filePath}.analytics.json`;
    this.maxAccounts = maxAccounts;
    this.maxPosts = maxPosts;
    this.queue = Promise.resolve();
    this.locks = new Set();
  }

  async initialize() {
    if (this.pool) {
      await this.transaction(async client => {
        await client.query(`CREATE TABLE IF NOT EXISTS ${TABLE} (
          username varchar(15) PRIMARY KEY, user_id text NOT NULL, posts jsonb NOT NULL,
          updated_at timestamptz NOT NULL DEFAULT now(), backfill jsonb NOT NULL DEFAULT '{}'::jsonb)`);
        await client.query(`ALTER TABLE ${TABLE} ADD COLUMN IF NOT EXISTS backfill jsonb NOT NULL DEFAULT '{}'::jsonb`);
        await this.trimAccounts(client);
        const oversized = await client.query(`SELECT username, posts FROM ${TABLE}
          WHERE (SELECT count(*) FROM jsonb_object_keys(posts)) > $1`, [this.maxPosts]);
        for (const row of oversized.rows) {
          await client.query(`UPDATE ${TABLE} SET posts = $2::jsonb WHERE username = $1`,
            [row.username, JSON.stringify(this.trimPosts(row.posts))]);
        }
      });
    } else {
      await this.updateFile(data => {
        let changed = this.trimAccountsInFile(data);
        for (const entry of Object.values(data)) {
          if (Object.keys(entry.posts || {}).length <= this.maxPosts) continue;
          entry.posts = this.trimPosts(entry.posts);
          changed = true;
        }
        return changed;
      });
    }
  }

  async close() { await this.queue; }

  async record(username, userId, posts, backfill = null, client = null, signal = null) {
    if (!userId || signal?.aborted) return;
    const values = Object.fromEntries(posts.filter(post => /^\d+$/.test(post.id || "")).map(post => [post.id, post]));
    const merge = old => ({
      userId,
      posts: this.trimPosts({ ...(old?.userId === userId ? old.posts : {}), ...values }),
      backfill: backfill ?? (old?.userId === userId ? old.backfill : {}) ?? {},
      updatedAt: Date.now(),
    });
    if (this.pool) {
      await this.transaction(async connection => {
        if (signal?.aborted) return;
        await this.writeEntry(connection, username, merge(await this.readEntry(username, connection)));
        await this.trimAccounts(connection);
      }, client);
    } else {
      await this.updateFile(data => {
        if (signal?.aborted) return false;
        data[username] = merge(Object.hasOwn(data, username) ? data[username] : null);
        this.trimAccountsInFile(data);
        return true;
      });
    }
  }

  async deleteAccount(username) {
    if (this.pool) {
      await this.transaction(client => client.query(`DELETE FROM ${TABLE} WHERE username = $1`, [username]));
    } else {
      await this.updateFile(data => {
        if (!Object.hasOwn(data, username)) return false;
        delete data[username];
        return true;
      });
    }
  }

  async renameAccount(oldKey, newKey, userId) {
    if (oldKey === newKey) return;
    const merge = (source, target) => {
      if (userId && source.userId !== userId) return null;
      if (source.userId !== target?.userId) return source;
      const [older, newer] = source.updatedAt > target.updatedAt ? [target, source] : [source, target];
      return {
        ...newer,
        posts: this.trimPosts({ ...older.posts, ...newer.posts }),
        backfill: newer.backfill?.status ? newer.backfill : older.backfill,
      };
    };
    if (this.pool) {
      await this.transaction(async client => {
        const source = await this.readEntry(oldKey, client);
        if (!source) return;
        const entry = merge(source, await this.readEntry(newKey, client));
        if (entry) await this.writeEntry(client, newKey, entry);
        await client.query(`DELETE FROM ${TABLE} WHERE username = $1`, [oldKey]);
      });
    } else {
      await this.updateFile(data => {
        if (!Object.hasOwn(data, oldKey)) return false;
        const entry = merge(data[oldKey], Object.hasOwn(data, newKey) ? data[newKey] : null);
        if (entry) data[newKey] = entry;
        delete data[oldKey];
        return true;
      });
    }
  }

  async withBackfillLock(username, run) {
    if (this.pool) {
      const client = await this.pool.connect();
      let connectionError;
      try {
        let locked;
        try {
          const result = await client.query("SELECT pg_try_advisory_lock(hashtext('analytics_backfill'), hashtext($1)) AS locked", [username]);
          locked = result.rows[0].locked;
        } catch (error) {
          connectionError = error;
          throw error;
        }
        if (!locked) return null;
        try { return await run(client); }
        finally {
          try {
            await client.query("SELECT pg_advisory_unlock(hashtext('analytics_backfill'), hashtext($1))", [username]);
          } catch (error) {
            connectionError = error;
            throw error;
          }
        }
      } finally { client.release(connectionError); }
    }
    if (this.locks.has(username)) return null;
    this.locks.add(username);
    try { return await run(); } finally { this.locks.delete(username); }
  }

  async transaction(run, checkedOutClient) {
    const client = checkedOutClient || await this.pool.connect();
    let connectionError;
    try {
      await client.query("BEGIN");
      // Serialize writes across replicas so concurrent handles share one capacity.
      await client.query("SELECT pg_advisory_xact_lock(hashtext('twidget_analytics_archive'))");
      const result = await run(client);
      await client.query("COMMIT");
      return result;
    } catch (error) {
      try { await client.query("ROLLBACK"); }
      catch (rollbackError) { connectionError = rollbackError; }
      throw error;
    } finally {
      if (!checkedOutClient) client.release(connectionError);
    }
  }

  trimPosts(posts) {
    const entries = Object.entries(posts);
    if (entries.length <= this.maxPosts) return posts;
    entries.sort(([a, left], [b, right]) => right.ts - left.ts || b.localeCompare(a));
    return Object.fromEntries(entries.slice(0, this.maxPosts));
  }

  async trimAccounts(client) {
    await client.query(`DELETE FROM ${TABLE} WHERE username IN (
      SELECT username FROM ${TABLE} ORDER BY updated_at DESC, username OFFSET $1
    )`, [this.maxAccounts]);
  }

  trimAccountsInFile(data) {
    const keys = Object.keys(data);
    if (keys.length <= this.maxAccounts) return false;
    keys.sort((a, b) => data[b].updatedAt - data[a].updatedAt || a.localeCompare(b));
    for (const key of keys.slice(this.maxAccounts)) delete data[key];
    return true;
  }

  async readFile() {
    try { return JSON.parse(await fs.readFile(this.path, "utf8")); }
    catch (error) { if (error.code === "ENOENT") return {}; throw error; }
  }

  async updateFile(change) {
    const pending = this.queue.then(async () => {
      const data = Object.assign(Object.create(null), await this.readFile());
      if (!change(data)) return;
      await fs.mkdir(path.dirname(this.path), { recursive: true });
      await fs.writeFile(`${this.path}.tmp`, JSON.stringify(data), { mode: 0o600 });
      await fs.rename(`${this.path}.tmp`, this.path);
    });
    this.queue = pending.catch(() => {});
    await pending;
  }

  async readEntry(username, client = this.pool) {
    if (client) {
      const result = await client.query(`SELECT user_id, posts, updated_at, backfill FROM ${TABLE} WHERE username = $1`, [username]);
      const row = result.rows[0];
      return row && { userId: row.user_id, posts: row.posts, backfill: row.backfill, updatedAt: new Date(row.updated_at).getTime() };
    }
    await this.queue;
    const data = await this.readFile();
    return Object.hasOwn(data, username) ? data[username] : null;
  }

  async writeEntry(client, username, entry) {
    await client.query(`INSERT INTO ${TABLE} (username, user_id, posts, backfill, updated_at)
      VALUES ($1, $2, $3::jsonb, $4::jsonb, to_timestamp($5 / 1000.0))
      ON CONFLICT (username) DO UPDATE SET user_id = EXCLUDED.user_id, posts = EXCLUDED.posts,
        backfill = EXCLUDED.backfill, updated_at = EXCLUDED.updated_at`,
    [username, entry.userId, JSON.stringify(entry.posts), JSON.stringify(entry.backfill || {}), entry.updatedAt]);
  }

  async get(username, client) {
    const entry = await this.readEntry(username, client);
    const posts = Object.values(entry?.posts || {}).sort((a, b) => a.ts - b.ts);
    return {
      postCount: posts.filter(post => !post.isReply).length,
      replyCount: posts.filter(post => post.isReply).length,
      userName: username, userId: entry?.userId || "", scope: "all_stored", complete: false,
      updatedAt: entry?.updatedAt ?? null, posts,
      backfill: entry?.backfill?.status ? entry.backfill : { status: "not_started" },
      coverage: {
        earliestPostAt: posts[0]?.ts ?? null, latestPostAt: posts.at(-1)?.ts ?? null,
        sourceExhausted: entry?.backfill?.status === "exhausted",
        replyCoverage: entry?.backfill?.timelineMode === "with_replies" ? "reply_inclusive_timeline" : "incidental_or_unknown",
        semantics: "observed_post_creation_dates_not_guaranteed_continuous_coverage",
      },
      semantics: "latest_lifetime_counters_per_post_not_daily_movements",
    };
  }
}
