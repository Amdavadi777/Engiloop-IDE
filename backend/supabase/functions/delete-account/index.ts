// POST /functions/v1/delete-account  -> deletes the caller's account and all rows tied to it.
// Google Play requires in-app account deletion. Active subscriptions are not cancelled by
// this; the app tells the user to cancel in Google Play first.
import { admin, json, userFrom } from "../_shared/supabase.ts";

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const user = await userFrom(req);
  if (!user) return json({ error: "unauthorized" }, 401);
  const { error } = await admin().auth.admin.deleteUser(user.id);
  if (error) return json({ error: "delete_failed" }, 500);
  return json({ ok: true });
});
