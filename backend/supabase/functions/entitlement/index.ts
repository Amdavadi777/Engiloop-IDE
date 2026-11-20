// GET /functions/v1/entitlement  -> the caller's current entitlement (FREE if none).
import { toClient } from "../_shared/entitlement.ts";
import { admin, json, userFrom } from "../_shared/supabase.ts";

Deno.serve(async (req) => {
  if (req.method !== "GET") return json({ error: "method_not_allowed" }, 405);
  const user = await userFrom(req);
  if (!user) return json({ error: "unauthorized" }, 401);
  const { data, error } = await admin().from("entitlements").select("tier, product_id, state, expires_at, auto_renewing").eq("user_id", user.id).maybeSingle();
  if (error) return json({ error: "read_failed" }, 500);
  return json(toClient(data));
});
