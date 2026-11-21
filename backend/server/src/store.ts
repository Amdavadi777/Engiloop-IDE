// Database access. `Store` is what the API needs; `PgStore` implements it on PostgreSQL.
import pg from "pg";
import { readdir, readFile } from "node:fs/promises";
import { join } from "node:path";
import type { EntitlementRow } from "./entitlement.ts";

export interface User { id: string; email: string }

export interface OtpRecord {
  email: string;
  codeHash: string;
  expiresAt: Date;
  attempts: number;
  lastSentAt: Date;
  windowStartedAt: Date;
  sendsInWindow: number;
}

export interface StoredEntitlement extends EntitlementRow { purchase_token: string | null }

export interface Store {
  getOtp(email: string): Promise<OtpRecord | null>;
  putOtp(r: OtpRecord): Promise<void>;
  /** Adds one failed attempt and returns the new count. */
  bumpOtpAttempts(email: string): Promise<number>;
  deleteOtp(email: string): Promise<void>;

  findOrCreateUser(email: string): Promise<User>;
  userById(id: string): Promise<User | null>;
  /** Deletes the user; sessions, purchases and entitlements go with it. */
  deleteUser(id: string): Promise<void>;

  createSession(userId: string, tokenHash: string, expiresAt: Date): Promise<void>;
  /** Swaps a live refresh token for a new one in one step. Returns the owner, or null if the old token is unknown or expired. */
  rotateSession(oldHash: string, newHash: string, expiresAt: Date): Promise<string | null>;
  deleteSession(tokenHash: string): Promise<void>;

  purchaseOwner(token: string): Promise<{ userId: string; productId: string } | null>;
  /** Inserts unless the token exists. Returns the owner after the call. */
  claimPurchase(token: string, userId: string, productId: string): Promise<string>;
  deletePurchase(token: string, userId: string): Promise<void>;

  getEntitlement(userId: string): Promise<StoredEntitlement | null>;
  putEntitlement(userId: string, row: EntitlementRow, purchaseToken: string): Promise<void>;

  appConfig(): Promise<Record<string, unknown>>;
  /** Removes expired codes and sessions. */
  sweep(now: Date): Promise<void>;
}

export class PgStore implements Store {
  pool: pg.Pool;
  constructor(pool: pg.Pool) { this.pool = pool; }

  async getOtp(email: string): Promise<OtpRecord | null> {
    const { rows } = await this.pool.query("select * from otp_codes where email = $1", [email]);
    const r = rows[0];
    return r ? {
      email: r.email, codeHash: r.code_hash, expiresAt: r.expires_at, attempts: r.attempts,
      lastSentAt: r.last_sent_at, windowStartedAt: r.window_started_at, sendsInWindow: r.sends_in_window,
    } : null;
  }

  async putOtp(r: OtpRecord): Promise<void> {
    await this.pool.query(
      `insert into otp_codes (email, code_hash, expires_at, attempts, last_sent_at, window_started_at, sends_in_window)
       values ($1, $2, $3, $4, $5, $6, $7)
       on conflict (email) do update set code_hash = excluded.code_hash, expires_at = excluded.expires_at,
         attempts = excluded.attempts, last_sent_at = excluded.last_sent_at,
         window_started_at = excluded.window_started_at, sends_in_window = excluded.sends_in_window`,
      [r.email, r.codeHash, r.expiresAt, r.attempts, r.lastSentAt, r.windowStartedAt, r.sendsInWindow],
    );
  }

  async bumpOtpAttempts(email: string): Promise<number> {
    const { rows } = await this.pool.query("update otp_codes set attempts = attempts + 1 where email = $1 returning attempts", [email]);
    return rows[0]?.attempts ?? Number.MAX_SAFE_INTEGER;
  }

  async deleteOtp(email: string): Promise<void> {
    await this.pool.query("delete from otp_codes where email = $1", [email]);
  }

  async findOrCreateUser(email: string): Promise<User> {
    const { rows } = await this.pool.query(
      `insert into users (email) values ($1) on conflict (email) do update set email = excluded.email returning id, email`,
      [email],
    );
    return { id: rows[0].id, email: rows[0].email };
  }

  async userById(id: string): Promise<User | null> {
    const { rows } = await this.pool.query("select id, email from users where id = $1", [id]);
    return rows[0] ? { id: rows[0].id, email: rows[0].email } : null;
  }

  async deleteUser(id: string): Promise<void> {
    await this.pool.query("delete from users where id = $1", [id]);
  }

  async createSession(userId: string, tokenHash: string, expiresAt: Date): Promise<void> {
    await this.pool.query("insert into sessions (token_hash, user_id, expires_at) values ($1, $2, $3)", [tokenHash, userId, expiresAt]);
  }

  async rotateSession(oldHash: string, newHash: string, expiresAt: Date): Promise<string | null> {
    const client = await this.pool.connect();
    try {
      await client.query("begin");
      const { rows } = await client.query("delete from sessions where token_hash = $1 and expires_at > now() returning user_id", [oldHash]);
      const userId: string | undefined = rows[0]?.user_id;
      if (userId) await client.query("insert into sessions (token_hash, user_id, expires_at) values ($1, $2, $3)", [newHash, userId, expiresAt]);
      await client.query("commit");
      return userId ?? null;
    } catch (e) {
      await client.query("rollback");
      throw e;
    } finally {
      client.release();
    }
  }

  async deleteSession(tokenHash: string): Promise<void> {
    await this.pool.query("delete from sessions where token_hash = $1", [tokenHash]);
  }

  async purchaseOwner(token: string) {
    const { rows } = await this.pool.query("select user_id, product_id from purchases where purchase_token = $1", [token]);
    return rows[0] ? { userId: rows[0].user_id as string, productId: rows[0].product_id as string } : null;
  }

  async claimPurchase(token: string, userId: string, productId: string): Promise<string> {
    await this.pool.query(
      "insert into purchases (purchase_token, user_id, product_id) values ($1, $2, $3) on conflict (purchase_token) do nothing",
      [token, userId, productId],
    );
    const owner = await this.purchaseOwner(token);
    return owner!.userId;
  }

  async deletePurchase(token: string, userId: string): Promise<void> {
    await this.pool.query("delete from purchases where purchase_token = $1 and user_id = $2", [token, userId]);
  }

  async getEntitlement(userId: string): Promise<StoredEntitlement | null> {
    const { rows } = await this.pool.query(
      "select tier, product_id, state, expires_at, auto_renewing, purchase_token from entitlements where user_id = $1", [userId]);
    const r = rows[0];
    return r ? {
      tier: r.tier, product_id: r.product_id, state: r.state,
      expires_at: r.expires_at ? (r.expires_at as Date).toISOString() : null,
      auto_renewing: r.auto_renewing, purchase_token: r.purchase_token,
    } : null;
  }

  async putEntitlement(userId: string, row: EntitlementRow, purchaseToken: string): Promise<void> {
    await this.pool.query(
      `insert into entitlements (user_id, tier, product_id, state, expires_at, auto_renewing, purchase_token, updated_at)
       values ($1, $2, $3, $4, $5, $6, $7, now())
       on conflict (user_id) do update set tier = excluded.tier, product_id = excluded.product_id, state = excluded.state,
         expires_at = excluded.expires_at, auto_renewing = excluded.auto_renewing,
         purchase_token = excluded.purchase_token, updated_at = now()`,
      [userId, row.tier, row.product_id, row.state, row.expires_at, row.auto_renewing, purchaseToken],
    );
  }

  async appConfig(): Promise<Record<string, unknown>> {
    const { rows } = await this.pool.query("select key, value from app_config");
    return Object.fromEntries(rows.map((r) => [r.key, r.value]));
  }

  async sweep(now: Date): Promise<void> {
    await this.pool.query("delete from otp_codes where expires_at < $1 and window_started_at < $1::timestamptz - interval '1 hour'", [now]);
    await this.pool.query("delete from sessions where expires_at < $1", [now]);
  }
}

/** Applies migrations/*.sql in name order, once each, under an advisory lock (safe with several instances). */
export async function migrate(pool: pg.Pool, dir: string, log: (m: string) => void = () => {}): Promise<void> {
  const client = await pool.connect();
  try {
    await client.query("select pg_advisory_lock(7346501)");
    await client.query("create table if not exists schema_migrations (name text primary key, applied_at timestamptz not null default now())");
    const done = new Set((await client.query("select name from schema_migrations")).rows.map((r) => r.name as string));
    const files = (await readdir(dir)).filter((f) => f.endsWith(".sql")).sort();
    for (const f of files) {
      if (done.has(f)) continue;
      const sql = await readFile(join(dir, f), "utf8");
      await client.query("begin");
      try {
        await client.query(sql);
        await client.query("insert into schema_migrations (name) values ($1)", [f]);
        await client.query("commit");
        log(`applied migration ${f}`);
      } catch (e) {
        await client.query("rollback");
        throw new Error(`migration ${f} failed: ${e instanceof Error ? e.message : e}`);
      }
    }
  } finally {
    await client.query("select pg_advisory_unlock(7346501)").catch(() => {});
    client.release();
  }
}
