// POST /functions/v1/verify-purchase  { product_id, purchase_token, package_name }
// Verifies a Play subscription with Google, binds the token to the caller's account,
// acknowledges it, and returns the entitlement the app should apply.
import { PRODUCT_TIERS, toClient, validToken } from "../_shared/entitlement.ts";
import { PlayError } from "../_shared/google.ts";
import { admin, json, packageName, refreshFromGoogle, userFrom } from "../_shared/supabase.ts";

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const user = await userFrom(req);
  if (!user) return json({ error: "unauthorized" }, 401);

  let body: { product_id?: unknown; purchase_token?: unknown; package_name?: unknown };
  try { body = await req.json(); } catch { return json({ error: "bad_json" }, 400); }
  const productId = typeof body.product_id === "string" ? body.product_id : "";
  if (!(productId in PRODUCT_TIERS)) return json({ error: "unknown_product" }, 400);
  if (!validToken(body.purchase_token)) return json({ error: "bad_token" }, 400);
  if (body.package_name !== packageName()) return json({ error: "wrong_package" }, 400);
  const token = body.purchase_token;

  const db = admin();
  const { data: existing } = await db.from("purchases").select("user_id").eq("purchase_token", token).maybeSingle();
  if (existing && existing.user_id !== user.id) return json({ error: "token_owned_by_another_account" }, 409);
  if (!existing) {
    const { error } = await db.from("purchases").insert({ purchase_token: token, user_id: user.id, product_id: productId });
    if (error) return json({ error: "store_failed" }, 500);
  }

  try {
    const row = await refreshFromGoogle(db, user.id, productId, token);
    return json(toClient(row));
  } catch (e) {
    if (e instanceof PlayError && (e.status === 404 || e.status === 410)) return json({ error: "purchase_not_found" }, 404);
    console.error("verify failed", e instanceof Error ? e.message : e);
    return json({ error: "verification_failed" }, 502);
  }
});
