// Run with: node --test backend/supabase/functions/_shared/entitlement.test.ts  (Node 22.18+)
import { test } from "node:test";
import assert from "node:assert/strict";
import { fromSubscription, toClient, validToken } from "./entitlement.ts";

const now = new Date("2026-11-20T00:00:00Z");
const future = "2026-12-20T00:00:00Z";

test("active pro subscription", () => {
  const row = fromSubscription({
    subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
    lineItems: [{ productId: "engiloop_pro", expiryTime: future, autoRenewingPlan: { autoRenewEnabled: true } }],
  }, now);
  assert.equal(row.tier, "PRO");
  assert.equal(row.auto_renewing, true);
  assert.equal(toClient(row).expires_at, Date.parse(future));
});

test("highest tier wins across line items", () => {
  const row = fromSubscription({
    subscriptionState: "SUBSCRIPTION_STATE_ACTIVE",
    lineItems: [
      { productId: "engiloop_pro", expiryTime: "2027-01-01T00:00:00Z" },
      { productId: "engiloop_ultra", expiryTime: future },
    ],
  }, now);
  assert.equal(row.tier, "ULTRA");
});

test("on hold, expired, unknown product give FREE", () => {
  assert.equal(fromSubscription({ subscriptionState: "SUBSCRIPTION_STATE_ON_HOLD", lineItems: [{ productId: "engiloop_pro", expiryTime: future }] }, now).tier, "FREE");
  assert.equal(fromSubscription({ subscriptionState: "SUBSCRIPTION_STATE_ACTIVE", lineItems: [{ productId: "engiloop_pro", expiryTime: "2026-01-01T00:00:00Z" }] }, now).tier, "FREE");
  assert.equal(fromSubscription({ subscriptionState: "SUBSCRIPTION_STATE_ACTIVE", lineItems: [{ productId: "other", expiryTime: future }] }, now).tier, "FREE");
});

test("canceled keeps access until expiry", () => {
  assert.equal(fromSubscription({ subscriptionState: "SUBSCRIPTION_STATE_CANCELED", lineItems: [{ productId: "engiloop_pro", expiryTime: future }] }, now).tier, "PRO");
});

test("token validation", () => {
  assert.equal(validToken("abc"), false);
  assert.equal(validToken("a".repeat(20)), true);
  assert.equal(validToken("a".repeat(20) + "/../"), false);
  assert.equal(validToken(42), false);
});
