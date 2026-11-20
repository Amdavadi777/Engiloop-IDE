import { createClient, type SupabaseClient, type User } from "jsr:@supabase/supabase-js@2.49.4";
import { type EntitlementRow, fromSubscription } from "./entitlement.ts";
import { acknowledge, getSubscription } from "./google.ts";

export const cors = { "content-type": "application/json" };

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: cors });
}

export function admin(): SupabaseClient {
  return createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, { auth: { persistSession: false } });
}

/** The signed-in user from the request's bearer token, or null. */
export async function userFrom(req: Request): Promise<User | null> {
  const auth = req.headers.get("authorization");
  if (!auth?.startsWith("Bearer ")) return null;
  const { data, error } = await admin().auth.getUser(auth.slice(7));
  return error ? null : data.user;
}

export function packageName(): string {
  const p = Deno.env.get("ANDROID_PACKAGE_NAME");
  if (!p) throw new Error("ANDROID_PACKAGE_NAME is not set");
  return p;
}

/** Re-reads a purchase from Google and stores the resulting entitlement for its owner. */
export async function refreshFromGoogle(db: SupabaseClient, userId: string, productId: string, token: string): Promise<EntitlementRow> {
  const pkg = packageName();
  const sub = await getSubscription(pkg, token);
  const row = fromSubscription(sub);
  if (sub.acknowledgementState === "ACKNOWLEDGEMENT_STATE_PENDING" && row.tier !== "FREE") {
    await acknowledge(pkg, productId, token);
  }
  // An upgrade or resubscribe replaces an older token: forget the old one so a later
  // notification about it (it expires) cannot downgrade the account.
  if (sub.linkedPurchaseToken) {
    await db.from("purchases").delete().eq("purchase_token", sub.linkedPurchaseToken).eq("user_id", userId);
  }
  // A lapsed token only downgrades the account if it is the token that granted the current tier.
  const { data: current } = await db.from("entitlements").select("tier, purchase_token").eq("user_id", userId).maybeSingle();
  if (row.tier === "FREE" && current && current.tier !== "FREE" && current.purchase_token !== token) return row;
  const { error } = await db.from("entitlements").upsert({ user_id: userId, ...row, purchase_token: token, updated_at: new Date().toISOString() });
  if (error) throw new Error(error.message);
  return row;
}
