// Google Play Developer API with a service account (no Google SDK needed).
// The service account needs "View financial data" and "Manage orders and subscriptions"
// in Play Console → Users and permissions.
import { createSign } from "node:crypto";
import type { SubscriptionPurchaseV2 } from "./entitlement.ts";

const SCOPE = "https://www.googleapis.com/auth/androidpublisher";
const API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications";

export interface ServiceAccount { client_email: string; private_key: string; token_uri?: string }

/** What the API needs from Google Play. Tests pass a fake. */
export interface Play {
  getSubscription(packageName: string, token: string): Promise<SubscriptionPurchaseV2>;
  acknowledge(packageName: string, productId: string, token: string): Promise<void>;
}

export class PlayError extends Error {
  status: number;
  constructor(status: number, message: string) { super(message); this.status = status; }
}

function b64url(data: Buffer | string): string {
  return Buffer.from(data).toString("base64url");
}

export class GooglePlay implements Play {
  private sa: ServiceAccount;
  private cached: { token: string; expires: number } | null = null;

  constructor(sa: ServiceAccount) {
    if (!sa.client_email || !sa.private_key) throw new Error("The Google service account JSON has no client_email or private_key.");
    this.sa = sa;
  }

  private async accessToken(): Promise<string> {
    if (this.cached && this.cached.expires > Date.now() + 60_000) return this.cached.token;
    const tokenUri = this.sa.token_uri ?? "https://oauth2.googleapis.com/token";
    const now = Math.floor(Date.now() / 1000);
    const unsigned = `${b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }))}.${b64url(JSON.stringify({
      iss: this.sa.client_email, scope: SCOPE, aud: tokenUri, iat: now, exp: now + 3600,
    }))}`;
    const signature = createSign("RSA-SHA256").update(unsigned).sign(this.sa.private_key).toString("base64url");
    const res = await fetch(tokenUri, {
      method: "POST",
      headers: { "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: `${unsigned}.${signature}` }),
      signal: AbortSignal.timeout(15_000),
    });
    if (!res.ok) throw new PlayError(502, `Google token exchange failed: ${res.status}`);
    const json = await res.json() as { access_token: string; expires_in: number };
    this.cached = { token: json.access_token, expires: Date.now() + json.expires_in * 1000 };
    return json.access_token;
  }

  async getSubscription(packageName: string, token: string): Promise<SubscriptionPurchaseV2> {
    const res = await fetch(`${API}/${encodeURIComponent(packageName)}/purchases/subscriptionsv2/tokens/${encodeURIComponent(token)}`, {
      headers: { authorization: `Bearer ${await this.accessToken()}` },
      signal: AbortSignal.timeout(15_000),
    });
    if (!res.ok) throw new PlayError(res.status, `Play API returned ${res.status}`);
    return await res.json() as SubscriptionPurchaseV2;
  }

  /** Acknowledges a new subscription so Google does not refund it after three days. */
  async acknowledge(packageName: string, productId: string, token: string): Promise<void> {
    const url = `${API}/${encodeURIComponent(packageName)}/purchases/subscriptions/${encodeURIComponent(productId)}/tokens/${encodeURIComponent(token)}:acknowledge`;
    const res = await fetch(url, {
      method: "POST",
      headers: { authorization: `Bearer ${await this.accessToken()}`, "content-type": "application/json" },
      body: "{}",
      signal: AbortSignal.timeout(15_000),
    });
    if (!res.ok && res.status !== 409) throw new PlayError(res.status, `Acknowledge returned ${res.status}`);
  }
}

/** Used when no service account is configured: purchases can't be verified, and the API says so. */
export class NoPlay implements Play {
  async getSubscription(): Promise<SubscriptionPurchaseV2> { throw new PlayError(503, "Google Play verification is not configured on this server."); }
  async acknowledge(): Promise<void> { throw new PlayError(503, "Google Play verification is not configured on this server."); }
}
