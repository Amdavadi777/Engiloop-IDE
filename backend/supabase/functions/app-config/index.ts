// GET /functions/v1/app-config  -> public app configuration (minimum version, notices).
import { admin, json } from "../_shared/supabase.ts";

Deno.serve(async (req) => {
  if (req.method !== "GET") return json({ error: "method_not_allowed" }, 405);
  const { data, error } = await admin().from("app_config").select("key, value");
  if (error) return json({ error: "read_failed" }, 500);
  return json(Object.fromEntries((data ?? []).map((r: { key: string; value: unknown }) => [r.key, r.value])));
});
