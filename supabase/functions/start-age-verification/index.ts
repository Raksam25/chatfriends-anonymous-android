import { adminClient, authenticate, corsHeaders, json, rateLimit } from "../_shared/auth.ts";
import { configuredProvider } from "../_shared/age_provider.ts";

/**
 * POST (no body). Starts, or resumes, the caller's age verification.
 *   200 { status: "pending", url, expiresAt }   open `url` in a browser (url may be null for some providers)
 *   409 { error: "already_verified" }
 *   501 { error: "verification_unavailable" }   no provider configured: the app should hide Dating
 */
Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  try {
    const provider = configuredProvider();
    if (!provider) return json({ error: "verification_unavailable" }, 501);

    const admin = adminClient();
    const me = await authenticate(req, admin);
    if (!me) return json({ error: "unauthorized" }, 401);
    if (!(await rateLimit(admin, me, "start_age_verification", 20, 3600))) return json({ error: "rate_limited" }, 429);

    const rpc = async (fn: string, args: Record<string, unknown>) => {
      const { data, error } = await admin.rpc(fn, args);
      if (error) throw error;
      return data;
    };

    // Resume a live attempt instead of opening (and paying for) a second provider session.
    const pending = await rpc("pending_age_verification", { p_user: me });
    if (pending) return json({ status: "pending", url: pending.url, expiresAt: pending.expires_at });

    const session = await provider.start(me);
    const r = await rpc("begin_age_verification", {
      p_user: me, p_provider: provider.name, p_ref: session.providerRef, p_url: session.url,
    });
    return json({ status: r.status, url: r.url, expiresAt: r.expires_at });
  } catch (e) {
    const err = e as { code?: string; message?: string };
    if (err.code === "P0001") return json({ error: err.message }, 409);   // already_verified
    if (err.code === "42501") return json({ error: "forbidden" }, 403);
    if (err.code === "PT429") return json({ error: "rate_limited" }, 429);
    console.error("start-age-verification failed", e);
    return json({ error: "internal_error" }, 500);
  }
});
