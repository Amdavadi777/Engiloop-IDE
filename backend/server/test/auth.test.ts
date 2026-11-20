import { test } from "node:test";
import assert from "node:assert/strict";
import { RateLimiter, codeHash, newCode, normalizeEmail, sameHex, signAccess, verifyAccess } from "../src/auth.ts";
import { loadConfig } from "../src/config.ts";

const SECRET = "s".repeat(40);

test("access tokens verify, and fail when expired, forged or signed with another key", () => {
  const { token, exp } = signAccess(SECRET, "user-1", "a@b.co", 1000);
  assert.equal(exp, 4600);
  assert.equal(verifyAccess(SECRET, token, 1001)?.sub, "user-1");
  assert.equal(verifyAccess(SECRET, token, 4600), null);
  assert.equal(verifyAccess("t".repeat(40), token, 1001), null);
  const [h, , s] = token.split(".");
  const evil = Buffer.from(JSON.stringify({ sub: "admin", email: "x", iat: 0, exp: 9e9, typ: "access" })).toString("base64url");
  assert.equal(verifyAccess(SECRET, `${h}.${evil}.${s}`, 1001), null);
  const none = Buffer.from(JSON.stringify({ alg: "none" })).toString("base64url");
  assert.equal(verifyAccess(SECRET, `${none}.${token.split(".")[1]}.`, 1001), null);
});

test("codes are six digits and hashed per email", () => {
  for (let i = 0; i < 50; i++) assert.match(newCode(), /^\d{6}$/);
  const a = codeHash(SECRET, "a@b.co", "123456");
  assert.ok(sameHex(a, codeHash(SECRET, "a@b.co", "123456")));
  assert.ok(!sameHex(a, codeHash(SECRET, "c@b.co", "123456")));
  assert.ok(!sameHex(a, ""));
});

test("emails are normalised and checked", () => {
  assert.equal(normalizeEmail("  Dev@Example.COM "), "dev@example.com");
  assert.equal(normalizeEmail("no-at-sign"), null);
  assert.equal(normalizeEmail("a@b"), null);
  assert.equal(normalizeEmail(42), null);
  assert.equal(normalizeEmail("a@b.co\n"), "a@b.co");
  assert.equal(normalizeEmail("a b@c.co"), null);
});

test("rate limiter allows the limit then blocks until the window passes", () => {
  const r = new RateLimiter(2, 1000);
  assert.ok(r.take("ip", 0));
  assert.ok(r.take("ip", 10));
  assert.ok(!r.take("ip", 20));
  assert.ok(r.take("other", 20));
  assert.ok(r.take("ip", 1000));
});

test("config refuses weak or missing settings", () => {
  assert.throws(() => loadConfig({}), /DATABASE_URL is not set/);
  assert.throws(() => loadConfig({ DATABASE_URL: "postgres://x", JWT_SECRET: "short", DEV_LOG_CODES: "true" }), /at least 32/);
  assert.throws(() => loadConfig({ DATABASE_URL: "postgres://x", JWT_SECRET: SECRET, DEV_LOG_CODES: "true", NODE_ENV: "production" }), /DEV_LOG_CODES/);
  assert.throws(() => loadConfig({ DATABASE_URL: "postgres://x", JWT_SECRET: SECRET }), /SMTP_URL/);
  const c = loadConfig({ DATABASE_URL: "postgres://x", JWT_SECRET: SECRET, SMTP_URL: "smtp://localhost", MAIL_FROM: "a@b.co", TRUST_PROXY: "true" });
  assert.equal(c.host, "127.0.0.1");
  assert.equal(c.port, 8080);
  assert.equal(c.trustProxy, true);
  assert.equal(c.serviceAccount, null);
});
