// Pure mapping from Google Play's SubscriptionPurchaseV2 to an EngiLoop entitlement.
// Kept free of Deno/Supabase imports so it runs under `node --test` too.

export type Tier = "FREE" | "PRO" | "ULTRA";

export const PRODUCT_TIERS: Record<string, Tier> = {
  engiloop_pro: "PRO",
  engiloop_ultra: "ULTRA",
};

export interface LineItem {
  productId: string;
  expiryTime?: string;
  autoRenewingPlan?: { autoRenewEnabled?: boolean };
}

export interface SubscriptionPurchaseV2 {
  subscriptionState?: string;
  acknowledgementState?: string;
  linkedPurchaseToken?: string;
  testPurchase?: Record<string, unknown>;
  lineItems?: LineItem[];
}

export interface EntitlementRow {
  tier: Tier;
  product_id: string | null;
  state: string | null;
  expires_at: string | null;
  auto_renewing: boolean;
}

/** States in which the user keeps access until expiry. */
const ACCESS_STATES = new Set([
  "SUBSCRIPTION_STATE_ACTIVE",
  "SUBSCRIPTION_STATE_IN_GRACE_PERIOD",
  "SUBSCRIPTION_STATE_CANCELED",
]);

const RANK: Record<Tier, number> = { FREE: 0, PRO: 1, ULTRA: 2 };

export function fromSubscription(sub: SubscriptionPurchaseV2, now: Date = new Date()): EntitlementRow {
  const state = sub.subscriptionState ?? null;
  let best: { tier: Tier; item: LineItem; expiry: number } | null = null;
  for (const item of sub.lineItems ?? []) {
    const tier = PRODUCT_TIERS[item.productId];
    if (!tier) continue;
    const expiry = item.expiryTime ? Date.parse(item.expiryTime) : NaN;
    if (!Number.isFinite(expiry) || expiry <= now.getTime()) continue;
    if (!best || RANK[tier] > RANK[best.tier] || (tier === best.tier && expiry > best.expiry)) {
      best = { tier, item, expiry };
    }
  }
  if (!best || !state || !ACCESS_STATES.has(state)) {
    return { tier: "FREE", product_id: best?.item.productId ?? null, state, expires_at: null, auto_renewing: false };
  }
  return {
    tier: best.tier,
    product_id: best.item.productId,
    state,
    expires_at: new Date(best.expiry).toISOString(),
    auto_renewing: best.item.autoRenewingPlan?.autoRenewEnabled === true,
  };
}

/** The shape the Android app decodes (core/billing/Plans.kt `Entitlement`). */
export function toClient(row: EntitlementRow | null) {
  if (!row) return { tier: "FREE", expires_at: null, state: null, auto_renewing: false, product_id: null };
  return {
    tier: row.tier,
    expires_at: row.expires_at ? Date.parse(row.expires_at) : null,
    state: row.state,
    auto_renewing: row.auto_renewing,
    product_id: row.product_id,
  };
}

/** Purchase tokens are opaque base64url-ish strings from Google; reject anything else early. */
export function validToken(token: unknown): token is string {
  return typeof token === "string" && token.length >= 16 && token.length <= 4096 && /^[A-Za-z0-9._\-]+$/.test(token);
}
