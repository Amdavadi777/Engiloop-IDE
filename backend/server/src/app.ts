// The HTTP API. No framework: a small router over node:http.
import type { IncomingMessage, ServerResponse } from "node:http";
import { readFile } from "node:fs/promises";
import { join } from "node:path";
import {
  CODE_MAX_ATTEMPTS, CODE_MAX_PER_WINDOW, CODE_RESEND_MS, CODE_TTL_MS, CODE_WINDOW_MS, REFRESH_TTL_MS,
  RateLimiter, codeHash, newCode, newRefreshToken, normalizeEmail, sameHex, sameString, signAccess, tokenHash, verifyAccess,
} from "./auth.ts";
import { type EntitlementRow, PRODUCT_TIERS, fromSubscription, toClient, validToken } from "./entitlement.ts";
import { type Play, PlayError } from "./google.ts";
import type { Mailer } from "./mail.ts";
import type { Store, User } from "./store.ts";

export interface Deps {
  store: Store;
  play: Play;
  mailer: Mailer;
  jwtSecret: string;
  packageName: string;
  rtdnSecret: string;
  /** Read the client address from X-Forwarded-For (only when a reverse proxy you control sets it). */
  trustProxy: boolean;
  publicDir: string;
  now?: () => number;
  log?: (msg: string) => void;
}

class HttpError extends Error {
  status: number;
  constructor(status: number, code: string) { super(code); this.status = status; }
}

const MAX_BODY = 64 * 1024;

const STATIC: Record<string, { file: string; type: string }> = {
  "/delete-account": { file: "delete-account.html", type: "text/html; charset=utf-8" },
  "/delete-account.js": { file: "delete-account.js", type: "text/javascript; charset=utf-8" },
  "/delete-account.css": { file: "delete-account.css", type: "text/css; charset=utf-8" },
  "/privacy": { file: "privacy.html", type: "text/html; charset=utf-8" },
};

export function createApp(d: Deps) {
  const now = d.now ?? Date.now;
  const log = d.log ?? ((m: string) => console.log(m));
  const ipLimiter = new RateLimiter(30, 10 * 60_000); // sign-in calls per IP per 10 minutes

  function clientIp(req: IncomingMessage): string {
    if (d.trustProxy) {
      const xff = req.headers["x-forwarded-for"];
      const list = (Array.isArray(xff) ? xff.join(",") : xff ?? "").split(",").map((s) => s.trim()).filter(Boolean);
      // The proxy appends the address it saw, so the last entry is the one we can trust.
      if (list.length) return list[list.length - 1];
    }
    return req.socket.remoteAddress ?? "unknown";
  }

  async function body(req: IncomingMessage): Promise<Record<string, unknown>> {
    const chunks: Buffer[] = [];
    let size = 0;
    for await (const c of req) {
      size += (c as Buffer).length;
      if (size > MAX_BODY) throw new HttpError(413, "body_too_large");
      chunks.push(c as Buffer);
    }
    if (size === 0) return {};
    try {
      const v = JSON.parse(Buffer.concat(chunks).toString("utf8"));
      if (v && typeof v === "object" && !Array.isArray(v)) return v as Record<string, unknown>;
    } catch { /* fall through */ }
    throw new HttpError(400, "bad_json");
  }

  async function requireUser(req: IncomingMessage): Promise<User> {
    const h = req.headers.authorization;
    if (!h?.startsWith("Bearer ")) throw new HttpError(401, "unauthorized");
    const claims = verifyAccess(d.jwtSecret, h.slice(7), Math.floor(now() / 1000));
    if (!claims) throw new HttpError(401, "unauthorized");
    const user = await d.store.userById(claims.sub);
    if (!user) throw new HttpError(401, "unauthorized"); // deleted account
    return user;
  }

  async function issueSession(user: User) {
    const nowMs = now();
    const access = signAccess(d.jwtSecret, user.id, user.email, Math.floor(nowMs / 1000));
    const refresh = newRefreshToken();
    await d.store.createSession(user.id, tokenHash(refresh), new Date(nowMs + REFRESH_TTL_MS));
    return session(access, refresh, user);
  }

  function session(access: { token: string; exp: number }, refresh: string, user: User) {
    return {
      access_token: access.token,
      refresh_token: refresh,
      token_type: "bearer",
      expires_at: access.exp,
      expires_in: access.exp - Math.floor(now() / 1000),
      user: { id: user.id, email: user.email },
    };
  }

  /** Re-reads a purchase from Google and stores the resulting entitlement for its owner. */
  async function refreshFromGoogle(userId: string, productId: string, token: string): Promise<EntitlementRow> {
    const sub = await d.play.getSubscription(d.packageName, token);
    const row = fromSubscription(sub, new Date(now()));
    if (sub.acknowledgementState === "ACKNOWLEDGEMENT_STATE_PENDING" && row.tier !== "FREE") {
      await d.play.acknowledge(d.packageName, productId, token);
    }
    // An upgrade or resubscribe replaces an older token: forget the old one so a later
    // notification about it (it expires) cannot downgrade the account.
    if (sub.linkedPurchaseToken) await d.store.deletePurchase(sub.linkedPurchaseToken, userId);
    // A lapsed token only downgrades the account if it is the token that granted the current tier.
    const current = await d.store.getEntitlement(userId);
    if (row.tier === "FREE" && current && current.tier !== "FREE" && current.purchase_token !== token) return row;
    await d.store.putEntitlement(userId, row, token);
    return row;
  }

  // ---- handlers ---------------------------------------------------------------------------

  async function sendCode(req: IncomingMessage) {
    const email = normalizeEmail((await body(req)).email);
    if (!email) throw new HttpError(400, "invalid_email");
    const t = now();
    const prev = await d.store.getOtp(email);
    let windowStartedAt = new Date(t), sendsInWindow = 1;
    if (prev) {
      if (t - prev.lastSentAt.getTime() < CODE_RESEND_MS) throw new HttpError(429, "rate_limited");
      if (t - prev.windowStartedAt.getTime() < CODE_WINDOW_MS) {
        if (prev.sendsInWindow >= CODE_MAX_PER_WINDOW) throw new HttpError(429, "rate_limited");
        windowStartedAt = prev.windowStartedAt;
        sendsInWindow = prev.sendsInWindow + 1;
      }
    }
    const code = newCode();
    await d.store.putOtp({
      email, codeHash: codeHash(d.jwtSecret, email, code), expiresAt: new Date(t + CODE_TTL_MS), attempts: 0,
      lastSentAt: new Date(t), windowStartedAt, sendsInWindow,
    });
    try {
      await d.mailer.sendCode(email, code);
    } catch (e) {
      log(`mail send failed: ${e instanceof Error ? e.message : e}`);
      throw new HttpError(502, "email_failed");
    }
    return { ok: true };
  }

  async function verifyCode(req: IncomingMessage) {
    const b = await body(req);
    const email = normalizeEmail(b.email);
    const code = typeof b.code === "string" ? b.code.trim() : "";
    if (!email || !/^\d{6}$/.test(code)) throw new HttpError(400, "invalid_code");
    const otp = await d.store.getOtp(email);
    if (!otp || otp.expiresAt.getTime() <= now()) throw new HttpError(400, "code_expired");
    if (otp.attempts >= CODE_MAX_ATTEMPTS) throw new HttpError(429, "too_many_attempts");
    if (!sameHex(codeHash(d.jwtSecret, email, code), otp.codeHash)) {
      const attempts = await d.store.bumpOtpAttempts(email);
      throw new HttpError(attempts >= CODE_MAX_ATTEMPTS ? 429 : 400, attempts >= CODE_MAX_ATTEMPTS ? "too_many_attempts" : "invalid_code");
    }
    // Spend the code first, so it can't be used twice.
    await d.store.deleteOtp(email);
    const user = await d.store.findOrCreateUser(email);
    return issueSession(user);
  }

  async function refresh(req: IncomingMessage) {
    const t = (await body(req)).refresh_token;
    if (typeof t !== "string" || t.length < 20 || t.length > 200) throw new HttpError(401, "invalid_refresh_token");
    const fresh = newRefreshToken();
    const userId = await d.store.rotateSession(tokenHash(t), tokenHash(fresh), new Date(now() + REFRESH_TTL_MS));
    if (!userId) throw new HttpError(401, "invalid_refresh_token");
    const user = await d.store.userById(userId);
    if (!user) throw new HttpError(401, "invalid_refresh_token");
    return session(signAccess(d.jwtSecret, user.id, user.email, Math.floor(now() / 1000)), fresh, user);
  }

  async function logout(req: IncomingMessage) {
    const t = (await body(req)).refresh_token;
    if (typeof t === "string" && t.length <= 200) await d.store.deleteSession(tokenHash(t));
    return { ok: true };
  }

  async function entitlement(req: IncomingMessage) {
    const user = await requireUser(req);
    return toClient(await d.store.getEntitlement(user.id));
  }

  async function verifyPurchase(req: IncomingMessage) {
    const user = await requireUser(req);
    const b = await body(req);
    const productId = typeof b.product_id === "string" ? b.product_id : "";
    if (!Object.hasOwn(PRODUCT_TIERS, productId)) throw new HttpError(400, "unknown_product");
    if (!validToken(b.purchase_token)) throw new HttpError(400, "bad_token");
    if (b.package_name !== d.packageName) throw new HttpError(400, "wrong_package");
    const token = b.purchase_token;
    const owner = await d.store.claimPurchase(token, user.id, productId);
    if (owner !== user.id) throw new HttpError(409, "token_owned_by_another_account");
    try {
      return toClient(await refreshFromGoogle(user.id, productId, token));
    } catch (e) {
      if (e instanceof PlayError && (e.status === 404 || e.status === 410)) throw new HttpError(404, "purchase_not_found");
      if (e instanceof PlayError && e.status === 503) throw new HttpError(503, "play_not_configured");
      log(`verify failed: ${e instanceof Error ? e.message : e}`);
      throw new HttpError(502, "verification_failed");
    }
  }

  async function deleteAccount(req: IncomingMessage) {
    const user = await requireUser(req);
    await d.store.deleteUser(user.id);
    await d.store.deleteOtp(user.email);
    log("account deleted");
    return { ok: true };
  }

  /** Google Play real-time developer notifications, pushed by a Pub/Sub push subscription. */
  async function rtdn(req: IncomingMessage, url: URL) {
    const given = url.searchParams.get("secret") ?? "";
    if (!d.rtdnSecret || !sameString(given, d.rtdnSecret)) throw new HttpError(403, "forbidden");
    let envelope: { message?: { data?: unknown } };
    try { envelope = await body(req); } catch { return { ok: true }; }
    const data = envelope.message?.data;
    if (typeof data !== "string") return { ok: true };
    let note: { subscriptionNotification?: { purchaseToken?: string; subscriptionId?: string } };
    try { note = JSON.parse(Buffer.from(data, "base64").toString("utf8")); } catch { return { ok: true }; }
    const token = note.subscriptionNotification?.purchaseToken;
    if (!validToken(token)) return { ok: true }; // test or one-time product notifications
    const purchase = await d.store.purchaseOwner(token);
    if (!purchase) return { ok: true }; // not linked by the app yet; verify-purchase will handle it
    try {
      await refreshFromGoogle(purchase.userId, purchase.productId, token);
    } catch (e) {
      log(`rtdn refresh failed: ${e instanceof Error ? e.message : e}`);
      throw new HttpError(500, "retry"); // Pub/Sub retries on non-2xx
    }
    return { ok: true };
  }

  type Handler = (req: IncomingMessage, url: URL) => Promise<unknown>;
  const routes: Record<string, Handler> = {
    "GET /health": async () => ({ ok: true }),
    "GET /v1/config": async () => d.store.appConfig(),
    "POST /v1/auth/code": sendCode,
    "POST /v1/auth/verify": verifyCode,
    "POST /v1/auth/refresh": refresh,
    "POST /v1/auth/logout": logout,
    "GET /v1/entitlement": entitlement,
    "POST /v1/purchases/verify": verifyPurchase,
    "DELETE /v1/account": deleteAccount,
    "POST /v1/play/rtdn": rtdn,
  };
  const limited = new Set(["POST /v1/auth/code", "POST /v1/auth/verify", "POST /v1/auth/refresh"]);

  function send(res: ServerResponse, status: number, value: unknown) {
    res.writeHead(status, {
      "content-type": "application/json; charset=utf-8",
      "cache-control": "no-store",
      "x-content-type-options": "nosniff",
    });
    res.end(JSON.stringify(value));
  }

  async function serveStatic(res: ServerResponse, path: string): Promise<boolean> {
    const s = STATIC[path];
    if (!s) return false;
    let content: Buffer;
    try { content = await readFile(join(d.publicDir, s.file)); } catch { return false; }
    res.writeHead(200, {
      "content-type": s.type,
      "cache-control": "no-cache",
      "x-content-type-options": "nosniff",
      "x-frame-options": "DENY",
      "referrer-policy": "no-referrer",
      "content-security-policy": "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; form-action 'none'; frame-ancestors 'none'; base-uri 'none'",
    });
    res.end(content);
    return true;
  }

  return async function handle(req: IncomingMessage, res: ServerResponse): Promise<void> {
    const started = now();
    const url = new URL(req.url ?? "/", "http://localhost");
    const key = `${req.method} ${url.pathname}`;
    let status = 500;
    try {
      const route = routes[key];
      if (!route) {
        if (req.method === "GET" && await serveStatic(res, url.pathname)) { status = 200; return; }
        const known = Object.keys(routes).some((k) => k.endsWith(` ${url.pathname}`));
        throw known ? new HttpError(405, "method_not_allowed") : new HttpError(404, "not_found");
      }
      if (limited.has(key) && !ipLimiter.take(clientIp(req), now())) throw new HttpError(429, "rate_limited");
      const result = await route(req, url);
      status = 200;
      send(res, status, result);
    } catch (e) {
      if (e instanceof HttpError) {
        status = e.status;
        send(res, status, { error: e.message });
      } else {
        log(`error on ${key}: ${e instanceof Error ? e.stack ?? e.message : e}`);
        status = 500;
        if (!res.headersSent) send(res, status, { error: "server_error" });
      }
    } finally {
      // Never log bodies, tokens or query strings (the RTDN secret is in the query).
      if (url.pathname !== "/health") log(`${req.method} ${url.pathname} ${status} ${now() - started}ms`);
    }
  };
}
