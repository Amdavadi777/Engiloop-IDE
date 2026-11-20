// Google Play Real-time developer notifications, delivered by a Pub/Sub push subscription to
// POST /functions/v1/rtdn?secret=<RTDN_SECRET>. Re-reads the subscription from Google (the
// notification itself is never trusted) and updates the owner's entitlement.
import { admin, json, refreshFromGoogle } from "../_shared/supabase.ts";

function sameSecret(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

Deno.serve(async (req) => {
  const expected = Deno.env.get("RTDN_SECRET") ?? "";
  const given = new URL(req.url).searchParams.get("secret") ?? "";
  if (!expected || !sameSecret(given, expected)) return json({ error: "forbidden" }, 403);

  let envelope: { message?: { data?: string } };
  try { envelope = await req.json(); } catch { return json({ ok: true }); }
  const data = envelope.message?.data;
  if (!data) return json({ ok: true });
  const note = JSON.parse(atob(data)) as { subscriptionNotification?: { purchaseToken: string; subscriptionId: string }; testNotification?: unknown };
  const sub = note.subscriptionNotification;
  if (!sub) return json({ ok: true }); // test or one-time product notifications

  const db = admin();
  const { data: purchase } = await db.from("purchases").select("user_id, product_id").eq("purchase_token", sub.purchaseToken).maybeSingle();
  if (!purchase) return json({ ok: true }); // not yet linked by the app; verify-purchase will handle it
  try {
    await refreshFromGoogle(db, purchase.user_id, purchase.product_id, sub.purchaseToken);
  } catch (e) {
    console.error("rtdn refresh failed", e instanceof Error ? e.message : e);
    return json({ error: "retry" }, 500); // Pub/Sub retries on non-2xx
  }
  return json({ ok: true });
});
