import { adminClient } from "../_shared/auth.ts";
import { configuredProvider, WebhookAuthError } from "../_shared/age_provider.ts";

/**
 * Provider -> us. Not called with a user JWT, so `verify_jwt = false` in config.toml: the provider's
 * signature IS the authentication. Anything that fails it gets 401 and changes nothing.
 * Idempotent: providers retry, and a repeated verdict returns 200.
 */
const MAX_BODY = 64 * 1024;

const reply = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

Deno.serve(async (req) => {
  if (req.method !== "POST") return reply({ error: "method_not_allowed" }, 405);
  try {
    const provider = configuredProvider();
    if (!provider) return reply({ error: "verification_unavailable" }, 501);

    const raw = await req.text();
    if (raw.length > MAX_BODY) return reply({ error: "too_large" }, 413);

    const verdict = await provider.parseWebhook(raw, req.headers);
    const { data, error } = await adminClient().rpc("complete_age_verification", {
      p_provider: provider.name, p_ref: verdict.providerRef, p_result: verdict.result, p_reason: verdict.reason ?? null,
    });
    if (error) throw error;
    return reply({ ok: true, status: data.status });
  } catch (e) {
    if (e instanceof WebhookAuthError) return reply({ error: "unauthorized" }, 401);
    const err = e as { code?: string; message?: string };
    if (err.code === "P0002") return reply({ error: "unknown_verification" }, 404);
    if (err.code === "P0001") return reply({ error: err.message }, 409);
    console.error("age-verification-webhook failed", e);
    return reply({ error: "internal_error" }, 500);
  }
});
