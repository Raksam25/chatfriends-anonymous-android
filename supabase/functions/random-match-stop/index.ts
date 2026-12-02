import { adminClient, authenticate, corsHeaders, json } from "../_shared/auth.ts";

// Leaves the random-match queue. Safe to call repeatedly.
Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  try {
    const admin = adminClient();
    const me = await authenticate(req, admin);
    if (!me) return json({ error: "unauthorized" }, 401);

    const { error } = await admin.from("match_queue").delete().eq("user_id", me);
    if (error) throw error;
    return json({ ok: true });
  } catch (e) {
    console.error("random-match-stop failed", e);
    return json({ error: "internal_error" }, 500);
  }
});
