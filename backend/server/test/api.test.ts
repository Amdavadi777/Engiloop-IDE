// End-to-end tests of the HTTP API over a real socket, with a fake Google Play and mailer.
// Runs against the in-memory store always, and also against PostgreSQL when
// TEST_DATABASE_URL is set, and against MySQL/MariaDB when TEST_MYSQL_URL is set
// (those databases are wiped, so use throwaway ones).
import { after, before, beforeEach, describe, test } from "node:test";
import assert from "node:assert/strict";
import { createServer, type Server } from "node:http";
import { join } from "node:path";
import pg from "pg";
import { createApp } from "../src/app.ts";
import type { SubscriptionPurchaseV2 } from "../src/entitlement.ts";
import { type Play, PlayError } from "../src/google.ts";
import mysql from "mysql2/promise";
import { MysqlStore, migrateMysql, mysqlPool } from "../src/mysql-store.ts";
import { PgStore, migrate, type Store } from "../src/store.ts";
import { MemoryStore } from "./memory-store.ts";

const SECRET = "x".repeat(40);
const RTDN = "r".repeat(30);
const PKG = "ai.engiloop.app";
const TOKEN_A = "tokenAAAAAAAAAAAAAAAAAAAA";
const TOKEN_B = "tokenBBBBBBBBBBBBBBBBBBBB";
const FUTURE = new Date(Date.now() + 30 * 86400_000).toISOString();

class FakePlay implements Play {
  subs = new Map<string, SubscriptionPurchaseV2>();
  acked: string[] = [];
  async getSubscription(_pkg: string, token: string) {
    const s = this.subs.get(token);
    if (!s) throw new PlayError(404, "not found");
    return s;
  }
  async acknowledge(_pkg: string, _product: string, token: string) { this.acked.push(token); }
}

class FakeMailer {
  last = new Map<string, string>();
  async sendCode(to: string, code: string) { this.last.set(to, code); }
}

const backends: { name: string; make: () => Promise<{ store: Store; reset: () => Promise<void>; close: () => Promise<void> }> }[] = [
  { name: "memory", make: async () => { let s = new MemoryStore(); return { get store() { return s; }, reset: async () => { s = new MemoryStore(); }, close: async () => {} }; } },
];
if (process.env.TEST_DATABASE_URL) {
  backends.push({
    name: "postgres",
    make: async () => {
      const pool = new pg.Pool({ connectionString: process.env.TEST_DATABASE_URL });
      await pool.query("drop schema public cascade; create schema public;");
      await migrate(pool, join(import.meta.dirname, "..", "migrations"));
      await migrate(pool, join(import.meta.dirname, "..", "migrations")); // second run must be a no-op
      const store = new PgStore(pool);
      return {
        store,
        reset: async () => { await pool.query("truncate users, otp_codes, sessions, purchases, entitlements cascade"); },
        close: () => pool.end(),
      };
    },
  });
}

if (process.env.TEST_MYSQL_URL) {
  backends.push({
    name: "mysql",
    make: async () => {
      const admin = await mysql.createConnection(process.env.TEST_MYSQL_URL!);
      for (const t of ["sessions", "entitlements", "purchases", "otp_codes", "app_config", "users"]) await admin.query(`drop table if exists ${t}`);
      await admin.end();
      const pool = mysqlPool(process.env.TEST_MYSQL_URL!);
      await migrateMysql(pool);
      await migrateMysql(pool); // second run must be a no-op
      const store = new MysqlStore(pool);
      return {
        store,
        reset: async () => {
          for (const t of ["sessions", "entitlements", "purchases", "otp_codes", "users"]) await pool.query(`delete from ${t}`);
        },
        close: () => pool.end(),
      };
    },
  });
}

for (const backend of backends) {
  describe(`API (${backend.name} store)`, () => {
    let server: Server;
    let base: string;
    let ctx: Awaited<ReturnType<typeof backend.make>>;
    let play: FakePlay;
    let mailer: FakeMailer;
    let clock = Date.now();

    before(async () => {
      ctx = await backend.make();
      server = createServer((req, res) => {
        void createApp({
          store: ctx.store, play, mailer, jwtSecret: SECRET, packageName: PKG, rtdnSecret: RTDN,
          trustProxy: false, publicDir: join(import.meta.dirname, "..", "public"), now: () => clock, log: () => {},
        })(req, res);
      });
      await new Promise<void>((r) => server.listen(0, "127.0.0.1", () => r()));
      const addr = server.address();
      base = `http://127.0.0.1:${typeof addr === "object" && addr ? addr.port : 0}`;
    });
    after(async () => { server.close(); await ctx.close(); });
    beforeEach(async () => { await ctx.reset(); play = new FakePlay(); mailer = new FakeMailer(); clock = Date.now(); });

    async function call(method: string, path: string, body?: unknown, token?: string) {
      const res = await fetch(base + path, {
        method,
        headers: { "content-type": "application/json", ...(token ? { authorization: `Bearer ${token}` } : {}) },
        body: body === undefined ? undefined : JSON.stringify(body),
      });
      return { status: res.status, body: await res.json().catch(() => null) as any };
    }

    async function signIn(email = "dev@example.com") {
      assert.equal((await call("POST", "/v1/auth/code", { email })).status, 200);
      const code = mailer.last.get(email.toLowerCase())!;
      const r = await call("POST", "/v1/auth/verify", { email, code });
      assert.equal(r.status, 200, JSON.stringify(r.body));
      return r.body as { access_token: string; refresh_token: string; expires_at: number; expires_in: number; user: { id: string; email: string } };
    }

    test("health and config are public", async () => {
      assert.deepEqual((await call("GET", "/health")).body, { ok: true });
      const c = await call("GET", "/v1/config");
      assert.equal(c.status, 200);
      assert.equal(c.body.min_version_code, 1);
    });

    test("email code sign-in returns a session in the shape the app decodes", async () => {
      const s = await signIn("Dev@Example.com");
      assert.equal(s.user.email, "dev@example.com");
      assert.ok(s.access_token.split(".").length === 3);
      assert.ok(s.refresh_token.length >= 40);
      assert.ok(s.expires_in > 3500 && s.expires_in <= 3600);
      assert.equal((await call("GET", "/v1/entitlement", undefined, s.access_token)).body.tier, "FREE");
    });

    test("a code works once", async () => {
      await call("POST", "/v1/auth/code", { email: "a@b.co" });
      const code = mailer.last.get("a@b.co")!;
      assert.equal((await call("POST", "/v1/auth/verify", { email: "a@b.co", code })).status, 200);
      assert.equal((await call("POST", "/v1/auth/verify", { email: "a@b.co", code })).body.error, "code_expired");
    });

    test("wrong codes lock the code after five tries", async () => {
      await call("POST", "/v1/auth/code", { email: "a@b.co" });
      const code = mailer.last.get("a@b.co")!;
      const wrong = code === "000000" ? "111111" : "000000";
      for (let i = 0; i < 4; i++) assert.equal((await call("POST", "/v1/auth/verify", { email: "a@b.co", code: wrong })).body.error, "invalid_code");
      assert.equal((await call("POST", "/v1/auth/verify", { email: "a@b.co", code: wrong })).body.error, "too_many_attempts");
      assert.equal((await call("POST", "/v1/auth/verify", { email: "a@b.co", code })).body.error, "too_many_attempts");
    });

    test("codes expire after ten minutes", async () => {
      await call("POST", "/v1/auth/code", { email: "a@b.co" });
      clock += 11 * 60_000;
      assert.equal((await call("POST", "/v1/auth/verify", { email: "a@b.co", code: mailer.last.get("a@b.co") })).body.error, "code_expired");
    });

    test("one code per minute and five per hour per email", async () => {
      assert.equal((await call("POST", "/v1/auth/code", { email: "a@b.co" })).status, 200);
      assert.equal((await call("POST", "/v1/auth/code", { email: "a@b.co" })).status, 429);
      for (let i = 0; i < 4; i++) { clock += 61_000; assert.equal((await call("POST", "/v1/auth/code", { email: "a@b.co" })).status, 200); }
      clock += 61_000;
      assert.equal((await call("POST", "/v1/auth/code", { email: "a@b.co" })).status, 429);
      clock += 3600_000;
      assert.equal((await call("POST", "/v1/auth/code", { email: "a@b.co" })).status, 200);
    });

    test("bad input is rejected", async () => {
      assert.equal((await call("POST", "/v1/auth/code", { email: "nope" })).body.error, "invalid_email");
      assert.equal((await call("POST", "/v1/auth/verify", { email: "a@b.co", code: "12" })).body.error, "invalid_code");
      const res = await fetch(base + "/v1/auth/code", { method: "POST", body: "{not json" });
      assert.equal(res.status, 400);
      assert.equal((await call("GET", "/nope")).status, 404);
      assert.equal((await call("GET", "/v1/auth/code")).status, 405);
    });

    test("refresh rotates the token and the old one stops working", async () => {
      const s = await signIn();
      const r = await call("POST", "/v1/auth/refresh", { refresh_token: s.refresh_token });
      assert.equal(r.status, 200);
      assert.notEqual(r.body.refresh_token, s.refresh_token);
      assert.equal((await call("POST", "/v1/auth/refresh", { refresh_token: s.refresh_token })).status, 401);
      assert.equal((await call("POST", "/v1/auth/refresh", { refresh_token: r.body.refresh_token })).status, 200);
    });

    test("logout ends the session", async () => {
      const s = await signIn();
      assert.equal((await call("POST", "/v1/auth/logout", { refresh_token: s.refresh_token })).status, 200);
      assert.equal((await call("POST", "/v1/auth/refresh", { refresh_token: s.refresh_token })).status, 401);
    });

    test("access tokens are checked", async () => {
      assert.equal((await call("GET", "/v1/entitlement")).status, 401);
      assert.equal((await call("GET", "/v1/entitlement", undefined, "a.b.c")).status, 401);
      const s = await signIn();
      const [h, b] = s.access_token.split(".");
      assert.equal((await call("GET", "/v1/entitlement", undefined, `${h}.${b}.forged`)).status, 401);
      clock += 3601_000;
      assert.equal((await call("GET", "/v1/entitlement", undefined, s.access_token)).status, 401);
    });

    test("verify purchase grants the plan, acknowledges once, and binds the token", async () => {
      const s = await signIn();
      play.subs.set(TOKEN_A, {
        subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
        acknowledgementState: "ACKNOWLEDGEMENT_STATE_PENDING",
        lineItems: [{ productId: "engiloop_pro", expiryTime: FUTURE, autoRenewingPlan: { autoRenewEnabled: true } }],
      });
      const req = { product_id: "engiloop_pro", purchase_token: TOKEN_A, package_name: PKG };
      const r = await call("POST", "/v1/purchases/verify", req, s.access_token);
      assert.equal(r.status, 200, JSON.stringify(r.body));
      assert.equal(r.body.tier, "PRO");
      assert.equal(r.body.expires_at, Date.parse(FUTURE));
      assert.deepEqual(play.acked, [TOKEN_A]);
      assert.equal((await call("GET", "/v1/entitlement", undefined, s.access_token)).body.tier, "PRO");

      const other = await signIn("other@example.com");
      assert.equal((await call("POST", "/v1/purchases/verify", req, other.access_token)).body.error, "token_owned_by_another_account");
    });

    test("verify purchase rejects bad requests", async () => {
      const s = await signIn();
      assert.equal((await call("POST", "/v1/purchases/verify", { product_id: "x", purchase_token: TOKEN_A, package_name: PKG }, s.access_token)).body.error, "unknown_product");
      assert.equal((await call("POST", "/v1/purchases/verify", { product_id: "engiloop_pro", purchase_token: "short", package_name: PKG }, s.access_token)).body.error, "bad_token");
      assert.equal((await call("POST", "/v1/purchases/verify", { product_id: "engiloop_pro", purchase_token: TOKEN_A, package_name: "evil" }, s.access_token)).body.error, "wrong_package");
      assert.equal((await call("POST", "/v1/purchases/verify", { product_id: "engiloop_pro", purchase_token: TOKEN_A, package_name: PKG }, s.access_token)).body.error, "purchase_not_found");
      assert.equal((await call("POST", "/v1/purchases/verify", { product_id: "toString", purchase_token: TOKEN_A, package_name: PKG }, s.access_token)).body.error, "unknown_product");
    });

    test("real-time notifications update the plan and need the secret", async () => {
      const s = await signIn();
      play.subs.set(TOKEN_A, { subscriptionState: "SUBSCRIPTION_STATE_ACTIVE", lineItems: [{ productId: "engiloop_ultra", expiryTime: FUTURE }] });
      await call("POST", "/v1/purchases/verify", { product_id: "engiloop_ultra", purchase_token: TOKEN_A, package_name: PKG }, s.access_token);
      const push = (token: string) => ({ message: { data: Buffer.from(JSON.stringify({ subscriptionNotification: { purchaseToken: token, subscriptionId: "engiloop_ultra" } })).toString("base64") } });

      assert.equal((await call("POST", "/v1/play/rtdn?secret=wrong", push(TOKEN_A))).status, 403);
      assert.equal((await call("POST", "/v1/play/rtdn", push(TOKEN_A))).status, 403);

      play.subs.set(TOKEN_A, { subscriptionState: "SUBSCRIPTION_STATE_ON_HOLD", lineItems: [{ productId: "engiloop_ultra", expiryTime: FUTURE }] });
      assert.equal((await call("POST", `/v1/play/rtdn?secret=${RTDN}`, push(TOKEN_A))).status, 200);
      assert.equal((await call("GET", "/v1/entitlement", undefined, s.access_token)).body.tier, "FREE");

      // Unknown tokens and test notifications are accepted and ignored.
      assert.equal((await call("POST", `/v1/play/rtdn?secret=${RTDN}`, push(TOKEN_B))).status, 200);
      assert.equal((await call("POST", `/v1/play/rtdn?secret=${RTDN}`, { message: { data: Buffer.from('{"testNotification":{}}').toString("base64") } })).status, 200);
    });

    test("an old token lapsing doesn't downgrade an account that moved to a new token", async () => {
      const s = await signIn();
      play.subs.set(TOKEN_A, { subscriptionState: "SUBSCRIPTION_STATE_ACTIVE", lineItems: [{ productId: "engiloop_pro", expiryTime: FUTURE }] });
      await call("POST", "/v1/purchases/verify", { product_id: "engiloop_pro", purchase_token: TOKEN_A, package_name: PKG }, s.access_token);
      play.subs.set(TOKEN_B, { subscriptionState: "SUBSCRIPTION_STATE_ACTIVE", linkedPurchaseToken: TOKEN_A, lineItems: [{ productId: "engiloop_ultra", expiryTime: FUTURE }] });
      assert.equal((await call("POST", "/v1/purchases/verify", { product_id: "engiloop_ultra", purchase_token: TOKEN_B, package_name: PKG }, s.access_token)).body.tier, "ULTRA");
      play.subs.set(TOKEN_A, { subscriptionState: "SUBSCRIPTION_STATE_EXPIRED", lineItems: [{ productId: "engiloop_pro", expiryTime: FUTURE }] });
      const push = { message: { data: Buffer.from(JSON.stringify({ subscriptionNotification: { purchaseToken: TOKEN_A } })).toString("base64") } };
      await call("POST", `/v1/play/rtdn?secret=${RTDN}`, push);
      assert.equal((await call("GET", "/v1/entitlement", undefined, s.access_token)).body.tier, "ULTRA");
    });

    test("deleting the account removes it and its sessions", async () => {
      const s = await signIn();
      play.subs.set(TOKEN_A, { subscriptionState: "SUBSCRIPTION_STATE_ACTIVE", lineItems: [{ productId: "engiloop_pro", expiryTime: FUTURE }] });
      await call("POST", "/v1/purchases/verify", { product_id: "engiloop_pro", purchase_token: TOKEN_A, package_name: PKG }, s.access_token);
      assert.equal((await call("DELETE", "/v1/account", undefined, s.access_token)).status, 200);
      assert.equal((await call("GET", "/v1/entitlement", undefined, s.access_token)).status, 401);
      assert.equal((await call("POST", "/v1/auth/refresh", { refresh_token: s.refresh_token })).status, 401);
      assert.equal(await ctx.store.purchaseOwner(TOKEN_A), null);
      // Signing in again with the same email gives a fresh account on Free.
      const again = await signIn();
      assert.notEqual(again.user.id, s.user.id);
      assert.equal((await call("GET", "/v1/entitlement", undefined, again.access_token)).body.tier, "FREE");
    });

    test("the web deletion page is served with a strict content policy", async () => {
      const res = await fetch(base + "/delete-account");
      assert.equal(res.status, 200);
      assert.match(res.headers.get("content-security-policy") ?? "", /script-src 'self'/);
      assert.match(await res.text(), /Delete your EngiLoop account/);
      assert.equal((await fetch(base + "/delete-account.js")).status, 200);
      assert.equal((await fetch(base + "/privacy")).status, 404); // until the owner adds public/privacy.html
    });
  });
}
