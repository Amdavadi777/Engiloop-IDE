// Sign-in primitives: access tokens (HS256 JWT), refresh tokens, 6-digit codes, rate limits.
import { createHash, createHmac, randomBytes, randomInt, timingSafeEqual } from "node:crypto";

export const ACCESS_TTL_S = 60 * 60;              // 1 hour
export const REFRESH_TTL_MS = 60 * 24 * 3600_000;   // 60 days
export const CODE_TTL_MS = 10 * 60_000;            // 10 minutes
export const CODE_MAX_ATTEMPTS = 5;
export const CODE_RESEND_MS = 60_000;              // one code per minute per email
export const CODE_WINDOW_MS = 3600_000;
export const CODE_MAX_PER_WINDOW = 5;              // five codes per hour per email

export function normalizeEmail(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const e = raw.trim().toLowerCase();
  if (e.length < 3 || e.length > 254) return null;
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(e) ? e : null;
}

export function newCode(): string {
  return randomInt(0, 1_000_000).toString().padStart(6, "0");
}

export function codeHash(secret: string, email: string, code: string): string {
  return createHmac("sha256", secret).update(`otp:${email}:${code}`).digest("hex");
}

export function sameHex(a: string, b: string): boolean {
  const x = Buffer.from(a, "hex"), y = Buffer.from(b, "hex");
  return x.length === y.length && x.length > 0 && timingSafeEqual(x, y);
}

export function sameString(a: string, b: string): boolean {
  const x = Buffer.from(a), y = Buffer.from(b);
  return x.length === y.length && timingSafeEqual(x, y);
}

export function newRefreshToken(): string {
  return randomBytes(32).toString("base64url");
}

export function tokenHash(token: string): string {
  return createHash("sha256").update(token).digest("hex");
}

export interface AccessClaims { sub: string; email: string; iat: number; exp: number }

export function signAccess(secret: string, sub: string, email: string, nowS: number): { token: string; exp: number } {
  const exp = nowS + ACCESS_TTL_S;
  const head = Buffer.from(JSON.stringify({ alg: "HS256", typ: "JWT" })).toString("base64url");
  const body = Buffer.from(JSON.stringify({ sub, email, iat: nowS, exp, typ: "access" })).toString("base64url");
  const sig = createHmac("sha256", secret).update(`${head}.${body}`).digest("base64url");
  return { token: `${head}.${body}.${sig}`, exp };
}

export function verifyAccess(secret: string, token: string, nowS: number): AccessClaims | null {
  const parts = token.split(".");
  if (parts.length !== 3) return null;
  const [head, body, sig] = parts;
  const expected = createHmac("sha256", secret).update(`${head}.${body}`).digest("base64url");
  if (!sameString(sig, expected)) return null;
  try {
    const h = JSON.parse(Buffer.from(head, "base64url").toString());
    if (h.alg !== "HS256") return null;
    const c = JSON.parse(Buffer.from(body, "base64url").toString());
    if (c.typ !== "access" || typeof c.sub !== "string" || typeof c.exp !== "number" || c.exp <= nowS) return null;
    return c as AccessClaims;
  } catch {
    return null;
  }
}

/** Fixed-window counter per key, in memory. Good enough for one server process. */
export class RateLimiter {
  private hits = new Map<string, { start: number; count: number }>();
  limit: number;
  windowMs: number;
  constructor(limit: number, windowMs: number) { this.limit = limit; this.windowMs = windowMs; }

  /** Counts one hit; false when the key is over its limit. */
  take(key: string, now: number): boolean {
    const h = this.hits.get(key);
    if (!h || now - h.start >= this.windowMs) {
      this.hits.set(key, { start: now, count: 1 });
      if (this.hits.size > 50_000) this.prune(now);
      return true;
    }
    h.count++;
    return h.count <= this.limit;
  }

  prune(now: number): void {
    for (const [k, h] of this.hits) if (now - h.start >= this.windowMs) this.hits.delete(k);
  }
}
